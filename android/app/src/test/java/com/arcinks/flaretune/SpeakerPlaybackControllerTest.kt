package com.arcinks.flaretune

import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongPage
import com.arcinks.flaretune.model.SpeakerCommandOutcome
import com.arcinks.flaretune.model.SpeakerCommandReceipt
import com.arcinks.flaretune.model.SpeakerSettingsDevice
import com.arcinks.flaretune.model.SpeakerStatusReceipt
import com.arcinks.flaretune.model.SpeakerTransportStatus
import com.arcinks.flaretune.playback.SpeakerLocalTransport
import com.arcinks.flaretune.playback.SpeakerOutputCheckpoint
import com.arcinks.flaretune.playback.SpeakerPlaybackController
import com.arcinks.flaretune.playback.SpeakerPlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeakerPlaybackControllerTest {
    @Test fun localLockPrecedesCastAndEndsAfterMatchedPauseAndStop() = runTest {
        val f = Fixture(this)
        f.reads += receipt(SpeakerTransportStatus.PLAYING)
        f.controller.play(f.song, f.device)
        assertEquals(listOf("lock"), f.events)
        assertEquals(SpeakerPlaybackState.STARTING, f.controller.state.value)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.PLAYING, f.controller.state.value)

        f.reads += receipt(SpeakerTransportStatus.PLAYING)
        f.reads += receipt(SpeakerTransportStatus.PLAYING)
        f.reads += receipt(SpeakerTransportStatus.PAUSED)
        f.controller.stop()
        f.controller.play(f.song, f.device)
        advanceUntilIdle()
        assertEquals(listOf("lock", "arm", "play", "state", "state", "pause", "state", "state", "stop", "clear", "unlock"),
            f.events)
        assertEquals(SpeakerPlaybackState.LOCAL_PAUSED, f.controller.state.value)
    }

    @Test fun onlyAnAcknowledgmentAndAnUnmatchedDeviceNeverProveQuiet() = runTest {
        val f = Fixture(this)
        f.reads += SpeakerStatusReceipt(null, null, null)
        f.reads += SpeakerStatusReceipt(null, null, null)
        f.reads += SpeakerStatusReceipt(null, null, null)
        f.controller.play(f.song, f.device)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.NOT_VERIFIED, f.controller.state.value)
        assertTrue(f.controller.state.value.locked)

        f.reads += SpeakerStatusReceipt(false, null, null)
        f.controller.stop()
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.STOP_NOT_VERIFIED, f.controller.state.value)
        assertFalse(f.events.any { it in setOf("pause", "stop", "unlock") })

        f.controller.confirmSpeakerStopped()
        advanceUntilIdle()
        assertEquals("unlock", f.events.last())
    }

    @Test fun errorsReadingDeviceAfterSendingLeaveLocalOutputLocked() = runTest {
        val f = Fixture(this)
        f.readError = ApiFailure(Failure.REQUEST, code = "SPEAKER_NOT_FOUND")
        f.controller.play(f.song, f.device)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.NOT_VERIFIED, f.controller.state.value)
        assertTrue(f.controller.state.value.locked)
        assertEquals(listOf("lock", "arm", "play", "state"), f.events)
    }

    @Test fun scopeChangeDuringReadbackNeverPublishesOldPlaybackOrSendsOldStop() = runTest {
        val f = Fixture(this)
        f.reads += SpeakerStatusReceipt(null, null, null)
        f.controller.play(f.song, f.device)
        runCurrent()
        val retired = f.connection
        f.active = null
        f.controller.authorityEnded(retired)
        advanceUntilIdle()
        f.controller.stop()
        assertEquals(SpeakerPlaybackState.PREVIOUS_SESSION, f.controller.state.value)
        assertEquals(listOf("lock", "arm", "play", "state"), f.events)
        assertTrue(f.disk.pending)
        f.controller.confirmSpeakerStopped()
        advanceUntilIdle()
        assertEquals("unlock", f.events.last())
    }

    @Test fun definiteMediaRejectionUnlocksWithoutReadingOrStoppingTheSpeaker() = runTest {
        val f = Fixture(this)
        f.playError = ApiFailure(Failure.REQUEST, code = "SPEAKER_MP3_REQUIRED")
        f.controller.play(f.song, f.device)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.UNSUPPORTED, f.controller.state.value)
        assertEquals(listOf("lock", "arm", "play", "clear", "unlock"), f.events)
    }

    @Test fun processRestartHoldsLocalOutputUntilPendingMarkerIsCleared() = runTest {
        val disk = MemoryCheckpoint()
        val first = Fixture(this, disk)
        first.reads += receipt(SpeakerTransportStatus.PLAYING)
        first.controller.play(first.song, first.device)
        advanceUntilIdle()
        assertTrue(disk.pending)

        val reopened = Fixture(this, disk, initialize = false)
        assertEquals(SpeakerPlaybackState.CHECKING_CHECKPOINT, reopened.controller.state.value)
        reopened.attachLocalTransport()
        assertEquals(listOf("lock"), reopened.events)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.PREVIOUS_SESSION, reopened.controller.state.value)
        assertTrue(reopened.controller.requiresStopBeforeLocalPlayback)
        reopened.controller.play(reopened.song, reopened.device)
        assertEquals(listOf("lock"), reopened.events)
        reopened.controller.confirmSpeakerStopped()
        advanceUntilIdle()
        assertFalse(disk.pending)
        assertEquals(listOf("lock", "clear", "unlock"), reopened.events)
    }

    @Test fun failedPendingWritePreventsSpeakerRequests() = runTest {
        val f = Fixture(this, MemoryCheckpoint(failArm = true))
        f.controller.play(f.song, f.device)
        advanceUntilIdle()
        assertEquals(SpeakerPlaybackState.CHECKPOINT_ARM_FAILED, f.controller.state.value)
        assertEquals(listOf("lock", "arm", "unlock"), f.events)
    }

    @Test fun failedClearKeepsLocalQuietAndAllowsRetry() = runTest {
        val disk = MemoryCheckpoint(pending = true, failClear = true)
        val f = Fixture(this, disk)
        f.controller.confirmSpeakerStopped()
        advanceUntilIdle()
        assertTrue(disk.pending)
        assertTrue(f.controller.requiresStopBeforeLocalPlayback)
        assertEquals(SpeakerPlaybackState.CHECKPOINT_CLEAR_FAILED, f.controller.state.value)
        assertEquals(listOf("clear"), f.events)

        disk.failClear = false
        f.controller.confirmSpeakerStopped()
        advanceUntilIdle()
        assertFalse(disk.pending)
        assertFalse(f.controller.requiresStopBeforeLocalPlayback)
        assertEquals(listOf("clear", "clear", "unlock"), f.events)
    }

    private data class MemoryCheckpoint(
        var pending: Boolean = false,
        var failArm: Boolean = false,
        var failClear: Boolean = false,
    )

    private class Fixture(
        scope: TestScope,
        val disk: MemoryCheckpoint = MemoryCheckpoint(),
        initialize: Boolean = true,
    ) {
        val song = Song(id = "track", title = "Song", source = "local", audioUrl = "https://example.test/media/track")
        val device = SpeakerSettingsDevice("speaker", "Speaker", "L05B", true)
        val events = mutableListOf<String>()
        val reads = ArrayDeque<SpeakerStatusReceipt>()
        var readError: ApiFailure? = null
        var playError: ApiFailure? = null
        private val api = object : AccountApi {
            override fun songs(query: String, offset: Int): SongPage = error("unused")
            override fun favorites(): List<Song> = error("unused")
            override fun lyrics(songId: String, resultRef: String?): LyricDocument = error("unused")
            override fun translateLyrics(resultRef: String): LyricDocument = error("unused")
            override fun changePassword(current: String, replacement: String) = Unit
            override fun logout() = Unit

            override fun playOnSpeaker(speakerId: String, songId: String, positionSeconds: Double): SpeakerCommandReceipt {
                events += "play"
                assertEquals(device.id, speakerId)
                assertEquals(song.id, songId)
                assertEquals(0.0, positionSeconds, 0.0)
                playError?.let { throw it }
                return SpeakerCommandReceipt(SpeakerCommandOutcome.SENT, AUDIO_ID)
            }

            override fun readSpeakerPlayback(speakerId: String): SpeakerStatusReceipt {
                events += "state"
                readError?.let { throw it }
                return reads.removeFirst()
            }

            override fun pauseSpeaker(speakerId: String): SpeakerCommandReceipt {
                events += "pause"
                return SpeakerCommandReceipt(SpeakerCommandOutcome.SENT)
            }

            override fun stopSpeaker(speakerId: String): SpeakerCommandReceipt {
                events += "stop"
                return SpeakerCommandReceipt(SpeakerCommandOutcome.SENT)
            }
        }
        val connection = ActiveConnection(
            SessionNetwork(InstanceAddress.parse("https://example.test")), api,
            AuthSession(Account("member", "member", "Member"), "csrf", false),
        )
        var active: ActiveConnection? = connection
        private val local = object : SpeakerLocalTransport {
            override fun currentSong() = song
            override fun lockLocalOutput(locked: Boolean) { events += if (locked) "lock" else "unlock" }
        }
        private val checkpoint = object : SpeakerOutputCheckpoint {
            override fun readPending() = disk.pending
            override fun savePending(pending: Boolean): Boolean {
                events += if (pending) "arm" else "clear"
                if (pending && disk.failArm || !pending && disk.failClear) return false
                disk.pending = pending
                return true
            }
        }
        val controller = SpeakerPlaybackController(
            scope, StandardTestDispatcher(scope.testScheduler), { active }, { local }, checkpoint,
        )

        init {
            if (initialize) {
                scope.runCurrent()
                events.clear()
            }
        }

        fun attachLocalTransport() = controller.lockReplacement(local)
    }

    companion object {
        private const val AUDIO_ID = "audio_0123"
        private fun receipt(status: SpeakerTransportStatus) = SpeakerStatusReceipt(true, AUDIO_ID, status)
    }
}
