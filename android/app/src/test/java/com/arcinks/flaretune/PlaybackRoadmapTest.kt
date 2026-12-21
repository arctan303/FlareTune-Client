package com.arcinks.flaretune

import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.BroadcastFrameClock
import androidx.media3.common.C
import androidx.media3.common.AdPlaybackState
import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Size
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.Loader
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.FlareTuneApi
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.PLAYBACK_VERIFICATION_HEADER
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.AvailabilityStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.TrackAvailability
import com.arcinks.flaretune.model.TrackCapabilities
import com.arcinks.flaretune.playback.PendingPlaybackSourceException
import com.arcinks.flaretune.playback.AudibleHandoff
import com.arcinks.flaretune.playback.AudioEffectPreset
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.playback.PlaybackAudioParameters
import com.arcinks.flaretune.playback.PlaybackAudioProcessor
import com.arcinks.flaretune.playback.PlaybackCrossfade
import com.arcinks.flaretune.playback.PlaybackLane
import com.arcinks.flaretune.playback.PlaybackLoadErrorPolicy
import com.arcinks.flaretune.playback.PlaybackRecovery
import com.arcinks.flaretune.playback.PlaybackTrackNavigation
import com.arcinks.flaretune.playback.PersistentTransportPlayer
import com.arcinks.flaretune.playback.QualifiedListeningTracker
import com.arcinks.flaretune.playback.crossfadeDurationMs
import com.arcinks.flaretune.playback.crossfadeGains
import com.arcinks.flaretune.playback.isConsecutiveAlbumTransition
import com.arcinks.flaretune.playback.item
import com.arcinks.flaretune.playback.navigatePlaybackTrack
import com.arcinks.flaretune.playback.normalizationGain
import com.arcinks.flaretune.playback.song
import com.arcinks.flaretune.playback.toSingleNextBundle
import com.arcinks.flaretune.playback.toSingleNextSong
import com.arcinks.flaretune.ui.PlaybackSnapshot
import com.arcinks.flaretune.ui.TrackCarouselController
import com.arcinks.flaretune.ui.TrackDirectionTracker
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackRoadmapTest {
    @Test fun soundAndVersionSurviveControllerAndSingleNextRoundTrips() {
        val song = track("one").copy(
            mediaType = "video",
            recordingVersion = "v2:hash",
            audioSizeBytes = 4096,
            audioSha256 = "f".repeat(64),
            trackGainDb = 2.0,
            trackPeak = 0.92,
            capabilities = TrackCapabilities(stream = true, seek = false, cacheable = true, offline = false),
            availability = TrackAvailability(AvailabilityStatus.TEMPORARILY_UNAVAILABLE, "SOURCE_UNAVAILABLE"),
            trackNumber = 3,
            discNumber = 2,
        )
        assertEquals(song, song.item().song())
        assertEquals(song, song.toSingleNextBundle().toSingleNextSong())
        assertNull(track("old-server").item().song().trackGainDb)
    }

    @Test fun reconnectRestartsSameOccurrenceAtItsPositionAndPauseCancelsTheWait() = runTest {
        var online = false
        var current = true
        val engine = TestEngine(listOf(track("a"), track("b")))
        engine.playWhenReady = true
        engine.position = 13_881L
        val failures = mutableListOf<Song>()
        val recovery = PlaybackRecovery(connection(), this, { online }, { current }, {}, { failures += it }, { _, _ -> })
        recovery.attach(engine.player)
        try {
            engine.fail(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            assertTrue(recovery.isWaitingForNetwork)
            advanceTimeBy(2_000); runCurrent()
            assertEquals(0, engine.prepares)
            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(5); runCurrent()
            assertEquals(1, engine.prepares)
            assertEquals(13_881L, engine.position)
            assertEquals(0, engine.index)
            assertTrue(failures.isEmpty())

            online = false
            engine.fail(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
            engine.player.pause()
            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(1_000); runCurrent()
            assertEquals(1, engine.prepares)
            assertFalse(recovery.isWaitingForNetwork)

            engine.player.play()
            online = false
            engine.fail(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            current = false
            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(5); runCurrent()
            assertEquals(1, engine.prepares)
        } finally { recovery.close() }
    }

    @Test fun failureBudgetCountsTwoRetriesPerOccurrenceAndExhaustsRepeatAll() = runTest {
        val engine = TestEngine(listOf(track("a"), track("b")))
        engine.repeatMode = Player.REPEAT_MODE_ALL
        engine.playWhenReady = true
        val exhausted = mutableListOf<String>()
        val recovery = PlaybackRecovery(connection(), this, { true }, { true }, {}, { exhausted += it.id }, { _, _ -> })
        recovery.attach(engine.player)
        try {
            repeat(6) {
                engine.fail(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
                advanceTimeBy(400); runCurrent()
            }
            assertEquals(listOf("a", "b"), exhausted)
            assertEquals(5, engine.prepares) // Two retries each, plus the initial prepare of b.
            assertEquals(1, engine.index)
            assertFalse(engine.playWhenReady)
        } finally { recovery.close() }
    }

    @Test fun pendingSongKeepsItsPositionAndQueueUntilVerifiedAndResolved() = runTest {
        val video = track("yt:abcdefghijk").copy(source = "youtube", audioUrl = "https://flare.test/media/youtube/audio/abcdefghijk")
        val pending = video.copy(audioUrl = "flaretune://pending/yt%3Aabcdefghijk")
        val local = track("local")
        var resolutions = 0
        val connection = connection { id ->
            assertEquals(video.id, id)
            resolutions++
            video
        }
        var online = false
        val engine = TestEngine(listOf(pending, local)).apply { playWhenReady = true; position = 12_345L }
        val recovery = PlaybackRecovery(connection, this, { online },
            { connection.network.isActive }, {}, { fail("The queue must stay on the pending occurrence") },
            { _, _ -> fail("A placeholder must become a resolved media item") }, StandardTestDispatcher(testScheduler))
        recovery.attach(engine.player)
        try {
            engine.fail(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PendingPlaybackSourceException())
            advanceTimeBy(5_000); runCurrent()
            assertTrue(recovery.isWaitingForNetwork)
            assertEquals(0, resolutions)
            assertEquals(0, engine.prepares)
            assertEquals(pending, engine.player.currentMediaItem!!.song())

            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(10); runCurrent()
            assertFalse(recovery.isWaitingForNetwork)
            assertEquals(1, resolutions)
            assertEquals(1, engine.prepares)
            assertTrue(engine.playWhenReady)
            assertEquals(12_345L, engine.position)
            assertEquals(0, engine.index)
            assertEquals(video, engine.player.currentMediaItem!!.song())
            assertEquals(local, engine.player.getMediaItemAt(1).song())
        } finally { recovery.close() }
    }

    @Test fun unresolvedTrackReturning404ReportsFailureAndStopsAfterTwoRetries() = runTest {
        val pending = track("opaque-track-id").copy(source = null, audioUrl = "flaretune://pending/opaque-track-id")
        var resolutions = 0
        val connection = connection {
            resolutions++
            throw ApiFailure(Failure.REQUEST, httpStatus = 404)
        }
        val engine = TestEngine(listOf(pending)).apply { playWhenReady = true }
        val failed = mutableListOf<Song>()
        val recovery = PlaybackRecovery(connection, this, { true }, { true }, {}, { failed += it },
            { _, _ -> fail("No playable locator was supplied") }, StandardTestDispatcher(testScheduler))
        recovery.attach(engine.player)
        try {
            repeat(3) {
                engine.fail(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PendingPlaybackSourceException())
                advanceTimeBy(400); runCurrent()
            }
            assertEquals(2, resolutions)
            assertEquals(2, engine.prepares)
            assertEquals(listOf(pending), failed)
            assertFalse(engine.playWhenReady)
            assertFalse(recovery.isWaitingForNetwork)
        } finally { recovery.close() }
    }

    @Test fun genericHttp404OrSourceUnavailableResolvesAnySourceAndDisabledSkipsImmediately() = runTest {
        val stale = track("track-kugou").copy(source = null, audioUrl = "https://flare.test/media/tracks/track-kugou")
        val fresh = stale.copy(audioUrl = "https://flare.test/media/tracks/track-kugou?v=2")
        val disabled = track("track-disabled").copy(source = "youtube")
        var resolutions = 0
        val connection = connection { id ->
            resolutions++
            when (id) {
                stale.id -> fresh
                disabled.id -> disabled.copy(availability = TrackAvailability(AvailabilityStatus.SOURCE_DISABLED, "SOURCE_DISABLED"))
                else -> error("Unexpected id $id")
            }
        }
        val engine = TestEngine(listOf(stale, disabled)).apply { playWhenReady = true; position = 4_000L }
        val failed = mutableListOf<Song>()
        val refreshedUrls = mutableListOf<Pair<String, String>>()
        val recovery = PlaybackRecovery(connection, this, { true }, { true }, {}, { failed += it },
            { original, updated -> refreshedUrls += original to updated }, StandardTestDispatcher(testScheduler))
        recovery.attach(engine.player)
        try {
            engine.failHttp(404, emptyMap())
            advanceTimeBy(400); runCurrent()
            assertEquals(1, resolutions)
            assertEquals(1, engine.prepares)
            assertEquals(listOf(stale.audioUrl to fresh.audioUrl), refreshedUrls)
            assertEquals(4_000L, engine.position)

            engine.index = 1
            engine.failHttp(503, emptyMap(), """{"ok":false,"error":"SOURCE_DISABLED","message":"disabled"}""".toByteArray())
            advanceTimeBy(400); runCurrent()
            assertEquals(1, resolutions)
            assertEquals(1, engine.prepares)
            assertEquals(listOf(disabled), failed)
            assertFalse(engine.playWhenReady)
        } finally { recovery.close() }
    }

    @Test fun firstParty401ResumesAtTheSamePositionOnceAfterVerification() = runTest {
        val connection = connection()
        val engine = TestEngine(listOf(track("a"), track("b")))
        engine.playWhenReady = true
        engine.position = 7_350L
        var online = true
        val recovery = PlaybackRecovery(connection, this, { online },
            { connection.network.isActive }, {}, { fail("An auth failure should not skip the queue") }, { _, _ -> })
        recovery.attach(engine.player)
        try {
            online = false
            engine.failHttp(401, mapOf(PLAYBACK_VERIFICATION_HEADER to listOf("1")))
            advanceTimeBy(1_000); runCurrent()
            assertEquals(0, engine.prepares)
            assertTrue(recovery.isWaitingForNetwork)

            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(10); runCurrent()
            assertEquals(1, engine.prepares)
            assertEquals(7_350L, engine.position)
            assertEquals(0, engine.index)

            online = false
            engine.failHttp(401, mapOf(PLAYBACK_VERIFICATION_HEADER to listOf("1")))
            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(1_000); runCurrent()
            assertEquals(1, engine.prepares)
            assertFalse(engine.playWhenReady)
        } finally { recovery.close() }
    }

    @Test fun pending401DoesNotResumeAfterPauseOrRevocationAndOrdinary409Retries() = runTest {
        val connection = connection()
        val engine = TestEngine(listOf(track("a"), track("b")))
        var online = true
        val recovery = PlaybackRecovery(connection, this, { online },
            { connection.network.isActive }, {}, { fail("Unexpected skip") }, { _, _ -> })
        recovery.attach(engine.player)
        try {
            engine.playWhenReady = true
            online = false
            engine.failHttp(401, mapOf(PLAYBACK_VERIFICATION_HEADER to listOf("1")))
            engine.player.pause()
            online = true
            recovery.onConnectivityChanged()
            advanceTimeBy(10); runCurrent()
            assertEquals(0, engine.prepares)

            engine.playWhenReady = true
            engine.failHttp(409, emptyMap())
            advanceTimeBy(400); runCurrent()
            assertEquals(1, engine.prepares)

            online = false
            engine.failHttp(401, mapOf(PLAYBACK_VERIFICATION_HEADER to listOf("1")))
            connection.network.retire()
            recovery.onConnectivityChanged()
            advanceTimeBy(1_000); runCurrent()
            assertEquals(1, engine.prepares)
        } finally { recovery.close() }
    }

    @Test fun incomingTrackOnlyBecomesAuthoritativeAfterActuallyPlayingTheOverlap() {
        val outgoing = TestEngine(listOf(track("a"), track("b")))
        outgoing.playWhenReady = true
        val incoming = TestEngine(emptyList())
        var time = 0L
        val handoffs = mutableListOf<AudibleHandoff>()
        val first = PlaybackLane(outgoing.player, PlaybackAudioProcessor())
        val standby = PlaybackLane(incoming.player, PlaybackAudioProcessor())
        val fade = PlaybackCrossfade(first, { standby }, { time }, { true }) { lane, heard ->
            assertSame(standby, lane)
            handoffs += heard
        }
        fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true))
        try {
            outgoing.position = 22_500
            fade.tick()
            assertEquals(1, incoming.prepares)
            assertFalse(incoming.playWhenReady)
            assertTrue(handoffs.isEmpty())

            time = 2_500
            outgoing.position = 25_000
            fade.tick()
            assertTrue(incoming.playWhenReady)
            assertSame(first, fade.active)

            time += 25
            outgoing.position = 25_025
            incoming.position = 25
            fade.tick()
            time += 2_475
            outgoing.position = 27_500
            incoming.position = 2_500
            fade.tick()
            assertTrue(first.transitionGain in 0.45f..0.58f)
            assertTrue(standby.transitionGain in 0.45f..0.58f)
            assertTrue(handoffs.isEmpty())

            time += 2_460
            outgoing.position = 29_960
            incoming.position = 4_960
            fade.tick()
            assertSame(first, fade.active)
            time += 40
            outgoing.position = 30_000
            incoming.position = 5_000
            fade.tick()
            assertSame(standby, fade.active)
            assertTrue(outgoing.released)
            assertEquals("b", handoffs.single().song.id)
            assertEquals(5_000L, handoffs.single().positionMs)
            assertEquals(5_000L, handoffs.single().audibleMs)
        } finally { fade.close() }
    }

    @Test fun queueModeChangeAndIdentityRetirementDropTheStandby() {
        val outgoing = TestEngine(listOf(track("a"), track("b")))
        outgoing.playWhenReady = true
        outgoing.position = 23_000
        val standby = TestEngine(emptyList())
        val next = TestEngine(emptyList())
        val lanes = ArrayDeque(listOf(standby, next))
        var current = true
        val primaryLane = PlaybackLane(outgoing.player, PlaybackAudioProcessor())
        val fade = PlaybackCrossfade(primaryLane, { PlaybackLane(lanes.removeFirst().player, PlaybackAudioProcessor()) }, { 0L },
            { current }) { _, _ -> fail("Unexpected handoff") }
        fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true))
        try {
            fade.tick()
            outgoing.player.repeatMode = Player.REPEAT_MODE_ALL
            assertTrue(standby.released)
            fade.tick()
            assertFalse(next.released)
            current = false
            fade.tick()
            assertTrue(next.released)
            assertSame(primaryLane, fade.active)
        } finally { fade.close() }
    }

    @Test fun manualTrackSwitchSeeksImmediatelyAndCancelsActiveNaturalCrossfade() {
        val outgoing = TestEngine(listOf(track("a"), track("b")))
        outgoing.playWhenReady = true
        outgoing.position = 24_000L
        val standby = TestEngine(emptyList())
        var standbyCreations = 0
        var time = 0L
        val lane = PlaybackLane(outgoing.player, PlaybackAudioProcessor())
        val transport = PersistentTransportPlayer(outgoing.player)
        transport.setSystemMetadataTransform { item, base, _ ->
            base.buildUpon().setTitle("lyrics:${item?.mediaId}").build()
        }
        val fade = PlaybackCrossfade(lane, {
            standbyCreations++
            PlaybackLane(standby.player, PlaybackAudioProcessor())
        }, { time }, { true }) { next, _ -> transport.adoptPlayer(next.player) }
        transport.crossfade = fade
        try {
            // Even when crossfade is enabled and a natural-boundary standby is prewarmed, manual skip is instant.
            fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = 5))
            fade.tick()
            assertEquals(1, standbyCreations)
            assertFalse(standby.released)

            assertFalse(navigatePlaybackTrack(transport, PlaybackTrackNavigation.SELECT, 1, "stale"))
            assertTrue(navigatePlaybackTrack(transport, PlaybackTrackNavigation.NEXT))
            assertTrue(standby.released)
            assertEquals(1, standbyCreations)
            assertEquals("b", transport.currentMediaItem?.mediaId)
            assertEquals("lyrics:b", transport.mediaMetadata.title)
        } finally { fade.close() }
    }

    @Test fun manualSeekDoesNotPrepareStandbyWhenCrossfadeIsDisabled() {
        val outgoing = TestEngine(listOf(track("a"), track("b"))).apply {
            playWhenReady = true
            position = 5_000L
        }
        val transport = PersistentTransportPlayer(outgoing.player)
        val fade = PlaybackCrossfade(PlaybackLane(outgoing.player, PlaybackAudioProcessor()),
            { error("Manual skip must not create a standby crossfade lane") }, { 0L }, { true }) { _, _ ->
            fail("Manual skip must not trigger crossfade handoff")
        }
        transport.crossfade = fade
        try {
            transport.seekToNextMediaItem()
            assertEquals("b", transport.currentMediaItem?.mediaId)
            assertEquals("b", transport.mediaMetadata.title)
            transport.seekToPreviousMediaItem()
            assertEquals("a", transport.currentMediaItem?.mediaId)
            assertEquals("a", transport.mediaMetadata.title)
        } finally { fade.close() }
    }

    @Test fun releasedSwipeFinishesScrollingToNextCardBeforeTriggeringTrackSwitch() = runTest {
        val clock = BroadcastFrameClock()
        val controller = TrackCarouselController("a", "a",
            CoroutineScope(backgroundScope.coroutineContext + clock), 8f, 0f)
        controller.viewportWidthPx = 400
        controller.startHorizontalDrag()
        controller.dragHorizontalBy(-160f, canGoPrevious = false, canGoNext = true, edgeResistanceLimitPx = 24f)
        var nextRequested = false
        controller.finishHorizontalDrag(-180f, canGoPrevious = false, canGoNext = true,
            isPreviousRestartOnly = false, commitDistancePx = 80f, flingVelocityPx = 700f,
            directionTracker = TrackDirectionTracker(PlaybackSnapshot()), onCommitHaptic = {},
            onNext = { nextRequested = true }, onPrevious = { fail("Unexpected previous") })

        // Card starts gliding immediately instead of freezing mid-way; switch triggers once landed.
        runCurrent()
        assertFalse(nextRequested)
        assertTrue(controller.dragOffset.isRunning)

        var frameNs = 0L
        repeat(30) {
            frameNs += 16_000_000L
            clock.sendFrame(frameNs)
            runCurrent()
        }
        assertEquals(-400f, controller.dragOffset.value, 0.5f)
        assertTrue(nextRequested)

        // When the new song arrives after landing, pending slide is already at progress=1f (no jump or double slide).
        val pending = requireNotNull(controller.buildPendingSlideIfNeeded("b", 1))
        assertEquals(1f, pending.progress.value, 0.001f)

        controller.runTrackSlide("b", "b", 1, animatorsEnabled = true)
        assertEquals("b", controller.committedSongId)
        assertNull(controller.activeSlide)
        assertEquals(0f, controller.dragOffset.value, 0.01f)
    }

    @Test fun outgoingNetworkFailureCannotKeepTheManuallySelectedLocalTrackBuffering() = runTest {
        val local = track("local-b").copy(audioUrl = "flaretune://audio/fixture/local-b")
        val outgoing = TestEngine(listOf(track("a"), local)).apply { playWhenReady = true }
        val transport = PersistentTransportPlayer(outgoing.player)
        val recovery = PlaybackRecovery(connection(), this, { false }, { true }, transport::invalidateSystemMetadata,
            { fail("A device disconnect should not skip tracks") }, { _, _ -> })
        transport.recovery = recovery
        recovery.attach(outgoing.player)
        val fade = PlaybackCrossfade(PlaybackLane(outgoing.player, PlaybackAudioProcessor()),
            { error("Manual skip must not create a standby lane") }, { 0L }, { true }) { _, _ -> fail("Unexpected handoff") }
        transport.crossfade = fade
        try {
            transport.seekToNextMediaItem()
            assertEquals("local-b", transport.currentMediaItem?.mediaId)
            assertFalse(recovery.isWaitingForNetwork)
            assertEquals(Player.STATE_READY, transport.playbackState)
        } finally {
            fade.close()
            recovery.close()
        }
    }

    @Test fun naturalBoundaryContinuesPrimaryQueueWhenMixedStandbyStartsBuffering() {
        for (endReason in listOf(Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)) {
            val next = track("b").copy(durationSeconds = 13.0)
            val outgoing = TestEngine(listOf(track("a"), next)).apply { playWhenReady = true }
            val standby = TestEngine(emptyList())
            val outgoingLane = PlaybackLane(outgoing.player, PlaybackAudioProcessor())
            val standbyLane = PlaybackLane(standby.player, PlaybackAudioProcessor())
            var pending: AudibleHandoff? = null
            val qualified = mutableListOf<Song>()
            val tracker = QualifiedListeningTracker { qualified += it }
            val fade = PlaybackCrossfade(outgoingLane, { standbyLane }, { 0L }, { true }, onAudibleFallback = { heard ->
                assertNull(pending)
                pending = heard
            }) { _, _ ->
                error("Buffering standby cannot take over")
            }
            outgoing.player.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    tracker.onMediaItemTransition()
                    pending?.takeIf { it.song.id == mediaItem?.mediaId }?.let(tracker::seedAudibleHandoff)
                    pending = null
                }
            })
            try {
                fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = 3))
                outgoing.position = 26_000L
                fade.tick()
                outgoing.position = 27_000L
                fade.tick()
                outgoing.position = 29_100L
                standby.position = 2_000L
                fade.tick()
                assertTrue(outgoing.player.pauseAtEndOfMediaItems)
                assertTrue(standby.outputGain > 0f)
                standby.playbackState = Player.STATE_BUFFERING

                outgoing.position = 30_000L
                outgoing.emitPause(endReason)

                assertTrue(standby.released)
                assertFalse(outgoing.player.pauseAtEndOfMediaItems)
                assertEquals(1f, outgoing.outputGain, 0f)
                val reachesBoundary = endReason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                assertEquals(reachesBoundary, outgoing.playWhenReady)
                assertEquals(if (reachesBoundary) 1 else 0, outgoing.index)
                assertEquals(if (reachesBoundary) 2_000L else 30_000L, outgoing.position)
                assertNull(pending)
                if (reachesBoundary) {
                    val listening = PlaybackSnapshot(current = next, playing = true, durationMs = 13_000L)
                    for (position in 2_000L..6_000L step 1_000L) tracker.observe(listening.copy(positionMs = position))
                    assertTrue(qualified.isEmpty())
                    tracker.observe(listening.copy(positionMs = 6_500L))
                    tracker.observe(listening.copy(positionMs = 7_000L))
                    assertEquals(listOf(next), qualified)
                }
            } finally { fade.close() }
        }
    }

    @Test fun learnedStartupLeadKeepsOneAndThreeSecondFadesAnchoredToTheNativeEnd() {
        for (seconds in listOf(1, 3)) for (actualStartup in listOf(100L, 350L)) {
            val outgoing = TestEngine(listOf(track("a"), track("b"))).apply { playWhenReady = true }
            val standby = TestEngine(emptyList())
            val outgoingLane = PlaybackLane(outgoing.player, PlaybackAudioProcessor())
            val standbyLane = PlaybackLane(standby.player, PlaybackAudioProcessor())
            val handoffs = mutableListOf<AudibleHandoff>()
            var time = 0L
            val fade = PlaybackCrossfade(outgoingLane, { standbyLane }, { time }, { true }) { _, heard -> handoffs += heard }
            try {
                fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = seconds))
                fade.onIsPlayingChanged(true)
                fade.observeOutputStart(outgoingLane, 250L)
                val configured = seconds * 1_000L
                val requestPosition = 30_000L - configured - 250L
                outgoing.position = requestPosition - 1_000L
                fade.tick()
                outgoing.position = requestPosition - 1L
                fade.tick()
                assertFalse(standby.playWhenReady)
                outgoing.position = requestPosition
                time = 5_000L
                fade.tick()
                assertTrue(standby.playWhenReady)

                outgoing.position = requestPosition + actualStartup + 12L
                standby.position = 12L
                time += actualStartup + 12L
                fade.tick()

                outgoing.position = 29_990L
                standby.position = configured + 250L - actualStartup - 10L
                fade.tick()
                assertTrue(handoffs.isEmpty())
                outgoing.position = 30_000L
                standby.position += 10L
                fade.tick()
                assertEquals(configured + 250L - actualStartup, handoffs.single().audibleMs)
            } finally { fade.close() }
        }
    }

    @Test fun gainCapsTruePeakAndOtherEnvelopesComposeIndependently() {
        val loud = track("loud").copy(trackGainDb = 8.0, trackPeak = 1.2)
        assertEquals(0.98f / 1.2f, normalizationGain(loud, true), 0.0001f)
        assertEquals(1f, normalizationGain(loud, false), 0f)
        assertEquals(1f, normalizationGain(loud.copy(trackPeak = null), true), 0f)
        val processor = PlaybackAudioProcessor().apply {
            adoptRenderedSong(loud.copy(trackGainDb = -6.020599913279624))
            configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        val engine = TestEngine(listOf(loud))
        PlaybackLane(engine.player, processor).apply {
            transitionGain = 0.5f
            apply(AudioPlaybackSettings(), sleepGain = 0.25f, focusGain = 0.4f)
        }
        assertArrayEquals(shortArrayOf(2_400, -2_400), processor.process(shortArrayOf(4_800, -4_800)))
        assertEquals(.05f, engine.outputGain, .0001f)
    }

    @Test fun originalIsBitExactAndChangingPresetsSmoothsGainAndLimitsPeaks() {
        val original = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 70, -70)
        val processor = PlaybackAudioProcessor().apply {
            configure(AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        assertArrayEquals(original, processor.process(original))
        assertTrue(processor.lastQueueInputBypassed)
        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.WIDE, strength = 1f)
        val samples = ShortArray(4_096) { if (it % 2 == 0) 30_000 else -30_000 }
        val result = processor.process(samples)
        assertFalse(processor.lastQueueInputBypassed)
        assertTrue(abs(result[0].toInt() - samples[0]) < 100)
        assertTrue(abs(result[2_000].toInt()) > 30_000)
        assertTrue(result.all { abs(it.toInt()) < Short.MAX_VALUE })
    }

    @Test fun audioProcessorResumesZeroCopyBypassWithCleanFiltersAfterGainOrLimiterEffect() {
        val processor = PlaybackAudioProcessor().apply {
            configure(AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        // 1. Original mode bypasses with partial-frame trailing byte preserved safely.
        val raw = ByteBuffer.allocateDirect(9).order(ByteOrder.nativeOrder()).apply {
            putShort(Short.MIN_VALUE); putShort(Short.MAX_VALUE)
            putShort(1234); putShort(-5678)
            put(0x5A.toByte())
            flip()
        }
        processor.queueInput(raw)
        assertTrue(processor.lastQueueInputBypassed)
        assertEquals(1, raw.remaining())
        assertEquals(0x5A.toByte(), raw.get())
        val out = processor.output.order(ByteOrder.nativeOrder())
        assertArrayEquals(
            shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 1234, -5678),
            ShortArray(out.remaining() / 2) { out.short },
        )

        // 2. Enable WIDE preset with peaky input so limiter engages, then disable back to ORIGINAL.
        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.WIDE, strength = 1f)
        processor.process(ShortArray(4_096) { if (it % 2 == 0) 30_000 else -30_000 })
        assertFalse(processor.lastQueueInputBypassed)

        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.ORIGINAL, strength = 0f)
        // Smooth transition runs through DSP until gain/effect/limiter all settle at unity.
        processor.process(ShortArray(4_096) { 0 })
        processor.process(ShortArray(44_100) { 0 })
        val probe = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 42, -42)
        assertArrayEquals(probe, processor.process(probe))
        assertTrue("Expected bypass to resume after limiter and effect settle", processor.lastQueueInputBypassed)

        // 3. Verify IIR filter state was cleared on bypass entry: charge BASS with DC, return to bypass, then re-enable BASS on silence.
        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.BASS, strength = 1f)
        processor.process(ShortArray(8_192) { 20_000 })
        assertFalse(processor.lastQueueInputBypassed)
        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.ORIGINAL, strength = 0f)
        processor.process(ShortArray(60_000) { 0 })
        assertArrayEquals(probe, processor.process(probe))
        assertTrue(processor.lastQueueInputBypassed)
        processor.parameters = PlaybackAudioParameters(preset = AudioEffectPreset.BASS, strength = 1f)
        val silentResult = processor.process(ShortArray(64) { 0 })
        assertTrue("Cleared filter state must produce silence on zero input", silentResult.all { it == 0.toShort() })

        // 4. ReplayGain disables bypass, and disabling normalizeVolume restores bypass.
        processor.parameters = PlaybackAudioParameters(normalizeVolume = true, preset = AudioEffectPreset.ORIGINAL)
        processor.adoptRenderedSong(track("rg").copy(trackGainDb = -6.0, trackPeak = 0.8))
        processor.process(ShortArray(64) { 10_000 })
        assertFalse(processor.lastQueueInputBypassed)
        processor.parameters = PlaybackAudioParameters(normalizeVolume = false, preset = AudioEffectPreset.ORIGINAL)
        processor.process(ShortArray(20_000) { 0 })
        assertArrayEquals(probe, processor.process(probe))
        assertTrue(processor.lastQueueInputBypassed)
    }

    @Test fun biquadEffectsBoostTargetBandsAndSupportFloatAnd24BitPcm() {
        val sampleRate = 48_000
        val bassSine = ShortArray(sampleRate / 4) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 70.0 * i / sampleRate) * 6_000.0).toInt().toShort()
        }
        val bassProcessor = PlaybackAudioProcessor().apply {
            parameters = PlaybackAudioParameters(normalizeVolume = false, preset = AudioEffectPreset.BASS, strength = 1f)
            configure(AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        val bassOut = bassProcessor.process(bassSine)
        val bassInRms = kotlin.math.sqrt(bassSine.drop(4_000).map { it.toDouble() * it }.average())
        val bassOutRms = kotlin.math.sqrt(bassOut.drop(4_000).map { it.toDouble() * it }.average())
        assertTrue("Expected audible BASS boost (>1.4x RMS), got ${bassOutRms / bassInRms}", bassOutRms / bassInRms > 1.4)

        val vocalSine = ShortArray(sampleRate / 4) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 2_200.0 * i / sampleRate) * 6_000.0).toInt().toShort()
        }
        val vocalProcessor = PlaybackAudioProcessor().apply {
            parameters = PlaybackAudioParameters(normalizeVolume = false, preset = AudioEffectPreset.VOCAL, strength = 1f)
            configure(AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        val vocalOut = vocalProcessor.process(vocalSine)
        val vocalInRms = kotlin.math.sqrt(vocalSine.drop(4_000).map { it.toDouble() * it }.average())
        val vocalOutRms = kotlin.math.sqrt(vocalOut.drop(4_000).map { it.toDouble() * it }.average())
        assertTrue("Expected audible VOCAL boost (>1.35x RMS), got ${vocalOutRms / vocalInRms}", vocalOutRms / vocalInRms > 1.35)

        val floatProcessor = PlaybackAudioProcessor().apply {
            parameters = PlaybackAudioParameters(normalizeVolume = true, preset = AudioEffectPreset.ORIGINAL)
            adoptRenderedSong(track("rg-float").copy(trackGainDb = -6.020599913279624, trackPeak = 1.0))
            assertEquals(C.ENCODING_PCM_FLOAT, configure(AudioFormat(48_000, 1, C.ENCODING_PCM_FLOAT)).encoding)
            flush(StreamMetadata.DEFAULT)
        }
        val floatInput = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).apply {
            putFloat(0.5f)
            putFloat(Float.NaN)
            flip()
        }
        floatProcessor.queueInput(floatInput)
        val floatOut = floatProcessor.output.order(ByteOrder.nativeOrder())
        assertEquals(0.25f, floatOut.float, 0.01f)
        assertEquals(0f, floatOut.float, 0.0001f)

        val pcm24Processor = PlaybackAudioProcessor().apply {
            parameters = PlaybackAudioParameters(normalizeVolume = true, preset = AudioEffectPreset.ORIGINAL)
            adoptRenderedSong(track("rg-24").copy(trackGainDb = -6.020599913279624, trackPeak = 1.0))
            assertEquals(C.ENCODING_PCM_24BIT, configure(AudioFormat(48_000, 1, C.ENCODING_PCM_24BIT)).encoding)
            flush(StreamMetadata.DEFAULT)
        }
        val pcm24Input = ByteBuffer.allocateDirect(3).order(ByteOrder.nativeOrder()).apply {
            val s = 4_000_000
            put((s and 0xFF).toByte())
            put(((s shr 8) and 0xFF).toByte())
            put(((s shr 16) and 0xFF).toByte())
            flip()
        }
        pcm24Processor.queueInput(pcm24Input)
        val pcm24Out = pcm24Processor.output.order(ByteOrder.nativeOrder())
        val outSample24 = (pcm24Out.get().toInt() and 0xFF) or
            ((pcm24Out.get().toInt() and 0xFF) shl 8) or
            (pcm24Out.get().toInt() shl 16)
        assertEquals(2_000_000.0, outSample24.toDouble(), 5_000.0)
    }

    @Test fun adaptiveLoudnessNormalizesTracksWithoutReplayGainAndBypassesWhenDisabled() {
        val sampleRate = 48_000
        val quietSine = ShortArray(sampleRate * 2) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 2_000.0).toInt().toShort()
        }
        val loudSine = ShortArray(sampleRate * 2) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 24_000.0).toInt().toShort()
        }
        val processor = PlaybackAudioProcessor().apply {
            parameters = PlaybackAudioParameters(normalizeVolume = true, preset = AudioEffectPreset.ORIGINAL)
            adoptRenderedSong(track("no-rg"))
            configure(AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
        }
        val quietOut = processor.process(quietSine)
        assertFalse(processor.lastQueueInputBypassed)
        val quietTail = quietOut.takeLast(4_800).maxOf { abs(it.toInt()) }
        assertTrue("Expected adaptive normalizer to boost quiet track, peak=$quietTail", quietTail > 3_000)

        processor.adoptRenderedSong(track("no-rg-loud"))
        val loudOut = processor.process(loudSine)
        val loudTail = loudOut.takeLast(4_800).maxOf { abs(it.toInt()) }
        assertTrue("Expected adaptive normalizer to attenuate loud track, peak=$loudTail", loudTail < 14_000)

        processor.parameters = PlaybackAudioParameters(normalizeVolume = false, preset = AudioEffectPreset.ORIGINAL)
        processor.process(ShortArray(20_000) { 0 })
        val probe = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 123, -123)
        assertArrayEquals(probe, processor.process(probe))
        assertTrue(processor.lastQueueInputBypassed)
    }

    @Test fun loadErrorPolicyRetriesOnlyMidStreamTransientDropsWhileOnline() {
        var online = true
        val policy = PlaybackLoadErrorPolicy(networkAvailable = { online })
        fun errorInfo(bytesLoaded: Long, exception: IOException, errorCount: Int = 1) =
            LoadErrorHandlingPolicy.LoadErrorInfo(
                LoadEventInfo(1L, DataSpec(Uri.parse("https://flare.test/media/audio/a.mp3")), Uri.parse("https://flare.test/media/audio/a.mp3"), emptyMap(), 0L, 1_000L, bytesLoaded),
                MediaLoadData(C.DATA_TYPE_MEDIA),
                exception,
                errorCount,
            )

        assertEquals(
            PlaybackLoadErrorPolicy.MID_STREAM_RETRY_DELAY_MS,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = IOException("connection reset"), errorCount = 1)),
        )
        assertEquals(
            PlaybackLoadErrorPolicy.MID_STREAM_RETRY_DELAY_MS,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = IOException("timeout"), errorCount = 2)),
        )
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = IOException("timeout"), errorCount = 3)),
        )
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 0L, exception = IOException("connect failed"), errorCount = 1)),
        )
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = PendingPlaybackSourceException(), errorCount = 1)),
        )
        val http403 = HttpDataSource.InvalidResponseCodeException(
            403, "Forbidden", null, emptyMap(), DataSpec(Uri.parse("https://flare.test/media/audio/a.mp3")), ByteArray(0),
        )
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = http403, errorCount = 1)),
        )
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = Loader.UnexpectedLoaderException(RuntimeException("boom")), errorCount = 1)),
        )
        online = false
        assertEquals(
            C.TIME_UNSET,
            policy.getRetryDelayMsFor(errorInfo(bytesLoaded = 512_000L, exception = IOException("offline"), errorCount = 1)),
        )
    }

    @Test fun crossfadeSuspendsWhenDisabledOrPausedAndScalesWakeupIntervalByRemainingTime() {
        val outgoing = TestEngine(listOf(track("a"), track("b")))
        val standby = TestEngine(emptyList())
        var wakeups = 0
        val fade = PlaybackCrossfade(
            PlaybackLane(outgoing.player, PlaybackAudioProcessor()),
            { PlaybackLane(standby.player, PlaybackAudioProcessor()) },
            { 0L },
            { true },
            onTickRequested = { wakeups++ },
        ) { _, _ -> }
        try {
            // Disabled crossfade -> null (suspend indefinitely).
            outgoing.playWhenReady = true
            assertNull(fade.nextTickMs)

            // Enabled crossfade while paused -> null (suspend indefinitely).
            outgoing.playWhenReady = false
            fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = 5))
            assertTrue(wakeups > 0)
            assertNull(fade.nextTickMs)

            // Playing far from 5s + 3s prewarm window on a 30s track -> long sleep, not 175ms.
            outgoing.playWhenReady = true
            outgoing.position = 0L
            assertEquals(21_500L, fade.nextTickMs)

            // Approaching the prewarm window -> 175ms cadence.
            outgoing.position = 21_700L
            assertEquals(175L, fade.nextTickMs)

            // Repeat-one opts out -> suspend.
            outgoing.player.repeatMode = Player.REPEAT_MODE_ONE
            assertNull(fade.nextTickMs)
            outgoing.player.repeatMode = Player.REPEAT_MODE_OFF

            // Inside prepare window -> standby prepares and active overlap ticks at 12ms.
            outgoing.position = 22_500L
            fade.tick()
            assertEquals(1, standby.prepares)
            outgoing.position = 25_000L
            fade.tick()
            assertEquals(12L, fade.nextTickMs)
        } finally { fade.close() }
    }

    @Test fun repeatOneAndShortTracksOptOutAndOverlapKeepsPeakReserve() {
        assertNull(crossfadeDurationMs(Player.REPEAT_MODE_ONE, 45_000L, 30_000L, 5_000L))
        assertNull(crossfadeDurationMs(Player.REPEAT_MODE_OFF, 45_000L, 9_999L, 5_000L))
        assertEquals(5_000L, crossfadeDurationMs(Player.REPEAT_MODE_OFF, 45_000L, 10_000L, 5_000L))
        for (step in 0..100) {
            val (old, next) = crossfadeGains(step / 100f)
            assertTrue(old + next <= 1.00001f)
            assertEquals(0.5f, old * old + next * next, 0.0001f)
        }
    }

    @Test fun consecutiveAlbumTransitionDetectionHandlesDiscTrackAndMissingMetadata() {
        val base = track("t1").copy(albumId = "album-1", discNumber = 1, trackNumber = 1)
        val next = track("t2").copy(albumId = "album-1", discNumber = 1, trackNumber = 2)
        // Same album, same disc, consecutive track -> exempt.
        assertTrue(isConsecutiveAlbumTransition(base, next))
        // Missing discNumber defaults to 1 on both sides.
        assertTrue(isConsecutiveAlbumTransition(base.copy(discNumber = null), next.copy(discNumber = null)))
        assertTrue(isConsecutiveAlbumTransition(base.copy(discNumber = null), next.copy(discNumber = 1)))
        // Same album, cross-disc -> not exempt.
        assertFalse(isConsecutiveAlbumTransition(
            track("d1t10").copy(albumId = "album-1", discNumber = 1, trackNumber = 10),
            track("d2t11").copy(albumId = "album-1", discNumber = 2, trackNumber = 11),
        ))
        assertFalse(isConsecutiveAlbumTransition(
            track("d1t10").copy(albumId = "album-1", discNumber = 1, trackNumber = 10),
            track("d2t1").copy(albumId = "album-1", discNumber = 2, trackNumber = 1),
        ))
        // Same album, skipped or reversed track -> not exempt.
        assertFalse(isConsecutiveAlbumTransition(base, next.copy(trackNumber = 3)))
        assertFalse(isConsecutiveAlbumTransition(next, base))
        // Different album -> not exempt.
        assertFalse(isConsecutiveAlbumTransition(base, next.copy(albumId = "album-2")))
        // Missing albumId or trackNumber -> not exempt.
        assertFalse(isConsecutiveAlbumTransition(base.copy(albumId = null), next))
        assertFalse(isConsecutiveAlbumTransition(base.copy(albumId = "  "), next.copy(albumId = "  ")))
        assertFalse(isConsecutiveAlbumTransition(base.copy(trackNumber = null), next))
        assertFalse(isConsecutiveAlbumTransition(base.copy(trackNumber = 0), next.copy(trackNumber = 1)))
        assertFalse(isConsecutiveAlbumTransition(base, next.copy(trackNumber = null)))
        assertFalse(isConsecutiveAlbumTransition(null, next))
        assertFalse(isConsecutiveAlbumTransition(base, null))
    }

    @Test fun crossfadeExemptsSameAlbumConsecutiveTracksButCrossfadesNonConsecutiveTransitions() {
        val t1 = track("a1").copy(albumId = "album-1", discNumber = 1, trackNumber = 1)
        val t2 = track("a2").copy(albumId = "album-1", discNumber = 1, trackNumber = 2)
        val t4 = track("a4").copy(albumId = "album-1", discNumber = 1, trackNumber = 4)
        val disc2t5 = track("d2t5").copy(albumId = "album-1", discNumber = 2, trackNumber = 5)
        val otherAlbum = track("b2").copy(albumId = "album-2", discNumber = 1, trackNumber = 2)

        fun assertCrossfadePrepared(first: Song, second: Song, shouldPrepare: Boolean) {
            val outgoing = TestEngine(listOf(first, second)).apply {
                playWhenReady = true
                position = 22_500L
            }
            val standby = TestEngine(emptyList())
            val fade = PlaybackCrossfade(
                PlaybackLane(outgoing.player, PlaybackAudioProcessor()),
                { PlaybackLane(standby.player, PlaybackAudioProcessor()) },
                { 0L },
                { true },
            ) { _, _ -> }
            try {
                fade.adopt(AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = 5))
                if (shouldPrepare) {
                    assertNotNull("Expected crossfade wakeup for ${first.id} -> ${second.id}", fade.nextTickMs)
                    fade.tick()
                    assertEquals("Expected standby prepare for ${first.id} -> ${second.id}", 1, standby.prepares)
                } else {
                    assertNull("Expected gapless exemption for ${first.id} -> ${second.id}", fade.nextTickMs)
                    fade.tick()
                    assertEquals("Expected no standby prepare for ${first.id} -> ${second.id}", 0, standby.prepares)
                }
            } finally {
                fade.close()
            }
        }

        // Same album consecutive -> gapless exemption.
        assertCrossfadePrepared(t1, t2, shouldPrepare = false)
        // Same album skipped track -> crossfade active.
        assertCrossfadePrepared(t1, t4, shouldPrepare = true)
        // Same album cross-disc -> crossfade active.
        assertCrossfadePrepared(t4, disc2t5, shouldPrepare = true)
        // Different album -> crossfade active.
        assertCrossfadePrepared(t1, otherAlbum, shouldPrepare = true)
    }

    @Test fun audibleIntroductionContributesToOneQualifiedEventWithoutCountingPreload() {
        val song = track("next").copy(durationSeconds = 20.0)
        val qualified = mutableListOf<Song>()
        val tracker = QualifiedListeningTracker { qualified += it }
        tracker.observe(PlaybackSnapshot(current = song, playing = false, durationMs = 20_000L))
        assertTrue(qualified.isEmpty())

        tracker.onMediaItemTransition()
        tracker.seedAudibleHandoff(AudibleHandoff(song, positionMs = 4_060L, audibleMs = 4_000L))
        tracker.onPositionDiscontinuity()
        val snapshot = PlaybackSnapshot(current = song, playing = true, durationMs = 20_000L)
        repeat(6) { tracker.observe(snapshot.copy(positionMs = 4_060L + 1_000L * it)) }
        assertTrue(qualified.isEmpty())
        tracker.observe(snapshot.copy(positionMs = 10_060L))
        tracker.observe(snapshot.copy(positionMs = 11_060L))
        assertEquals(listOf(song), qualified)
    }

    private fun connection(resolve: ((String) -> Song)? = null): ActiveConnection {
        val network = SessionNetwork(InstanceAddress.parse("https://flare.test"))
        val serviceApi = FlareTuneApi(network)
        val api = if (resolve == null) serviceApi else object : AccountApi by serviceApi {
            override fun song(id: String): Song = resolve(id)
        }
        return ActiveConnection(network, api, AuthSession(Account("account", "account", "Account"),
            "csrf", mustChangePassword = false))
    }

    private fun track(id: String) = Song(id, id, durationSeconds = 30.0, audioUrl = "https://flare.test/media/audio/$id.mp3")

    private fun PlaybackAudioProcessor.process(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach(input::putShort)
        input.flip()
        queueInput(input)
        val result = output.order(ByteOrder.nativeOrder())
        return ShortArray(result.remaining() / 2) { result.short }
    }

    private class TestEngine(songs: List<Song>) {
        private var items = songs.map(Song::item)
        private val listeners = mutableListOf<Player.Listener>()
        private var uids = items.map { Any() }
        var outputGain = 1f
        private var pausedAtEnd = false
        var playWhenReady = false
        var playbackState = Player.STATE_READY
        var repeatMode = Player.REPEAT_MODE_OFF
        var index = 0
        var position = 0L
        var prepares = 0
        var released = false
        private val timeline = object : Timeline() {
            override fun getWindowCount() = items.size
            override fun getPeriodCount() = items.size
            override fun getUidOfPeriod(periodIndex: Int): Any = uids[periodIndex]
            override fun getIndexOfPeriod(uid: Any) = uids.indexOf(uid)
            override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean) =
                period.set(null, uids[periodIndex], periodIndex, 30_000_000L, 0L, AdPlaybackState.NONE, false)
            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long) =
                window.set(uids[windowIndex], items[windowIndex], null, C.TIME_UNSET, C.TIME_UNSET,
                    C.TIME_UNSET, true, false, null, 0L, 30_000_000L, windowIndex, windowIndex, 0L)
        }

        @Suppress("UNCHECKED_CAST")
        val player = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            when (method.name) {
                "getApplicationLooper" -> Looper.getMainLooper()
                "getCurrentTimeline" -> timeline
                "getCurrentMediaItemIndex" -> index
                "getCurrentMediaItem" -> items.getOrNull(index)
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args[0] as Int]
                "getNextMediaItemIndex" -> timeline.getNextWindowIndex(index, repeatMode, false)
                "getPreviousMediaItemIndex" -> timeline.getPreviousWindowIndex(index, repeatMode, false)
                "getCurrentPosition" -> position
                "getContentPosition", "getBufferedPosition", "getContentBufferedPosition" -> position
                "getTotalBufferedDuration" -> 0L
                "getDuration" -> 30_000L
                "getRepeatMode" -> repeatMode
                "setRepeatMode" -> {
                    val next = args[0] as Int
                    if (next != repeatMode) {
                        repeatMode = next
                        listeners.toList().forEach { it.onRepeatModeChanged(next) }
                    }
                }
                "getShuffleModeEnabled" -> false
                "getAvailableCommands" -> Player.Commands.Builder().addAllCommands().build()
                "getMediaMetadata" -> items.getOrNull(index)?.mediaMetadata ?: MediaMetadata.EMPTY
                "getPlaylistMetadata" -> MediaMetadata.EMPTY
                "getAudioAttributes" -> AudioAttributes.DEFAULT
                "getAudioSessionId" -> C.AUDIO_SESSION_ID_UNSET
                "getCurrentTracks" -> Tracks.EMPTY
                "getCurrentCues" -> CueGroup.EMPTY_TIME_ZERO
                "getDeviceInfo" -> DeviceInfo.UNKNOWN
                "getDeviceVolume" -> 7
                "getTrackSelectionParameters" -> TrackSelectionParameters.DEFAULT
                "getSurfaceSize" -> Size(0, 0)
                "getVideoSize" -> VideoSize.UNKNOWN
                "getSeekBackIncrement", "getSeekForwardIncrement", "getMaxSeekToPreviousPosition" -> 0L
                "getCurrentAdGroupIndex", "getCurrentAdIndexInAdGroup" -> C.INDEX_UNSET
                "isDeviceMuted", "isPlayingAd", "isLoading" -> false
                "isCommandAvailable" -> true
                "getPlaybackSuppressionReason" -> Player.PLAYBACK_SUPPRESSION_REASON_NONE
                "getPauseAtEndOfMediaItems" -> pausedAtEnd
                "setPauseAtEndOfMediaItems" -> { pausedAtEnd = args[0] as Boolean }
                "getVolume" -> outputGain
                "setVolume" -> { outputGain = args[0] as Float }
                "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT
                "setPlaybackParameters", "setPreloadConfiguration" -> Unit
                "setMediaItems" -> {
                    items = args[0] as List<MediaItem>
                    uids = items.map { Any() }
                    index = args[1] as Int
                    position = args[2] as Long
                }
                "replaceMediaItem" -> {
                    val index = args[0] as Int
                    items = items.toMutableList().apply { this[index] = args[1] as MediaItem }
                    uids = uids.toMutableList().apply { this[index] = Any() }
                    listeners.toList().forEach { it.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) }
                }
                "getPlaybackState" -> playbackState
                "getPlayWhenReady" -> playWhenReady
                "isPlaying" -> playWhenReady && playbackState == Player.STATE_READY
                "play" -> { playWhenReady = true }
                "setPlayWhenReady" -> {
                    playWhenReady = args[0] as Boolean
                    listeners.toList().forEach { it.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
                }
                "pause" -> {
                    playWhenReady = false
                    listeners.toList().forEach { it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
                }
                "getPlayerError" -> null
                "prepare" -> { prepares++ }
                "hasNextMediaItem" -> index + 1 in items.indices
                "hasPreviousMediaItem" -> index - 1 in items.indices
                "seekToNextMediaItem" -> if (index + 1 in items.indices) {
                    index++
                    position = 0L
                    emitSeek()
                }
                "seekToPreviousMediaItem" -> if (index - 1 in items.indices) {
                    index--
                    position = 0L
                    emitSeek()
                }
                "seekToDefaultPosition" -> { index = args[0] as Int; position = 0L }
                "seekTo" -> {
                    index = args[0] as Int
                    position = args[1] as Long
                    emitSeek()
                }
                "addListener" -> { listeners.add(args[0] as Player.Listener) }
                "removeListener" -> { listeners.remove(args[0]) }
                "release" -> { released = true }
                else -> error("Unexpected call ${method.name}")
            }
        } as ExoPlayer

        fun emitPause(reason: Int) {
            playWhenReady = false
            listeners.toList().forEach { it.onPlayWhenReadyChanged(false, reason) }
        }

        private fun emitSeek() {
            val events = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_ITEM_TRANSITION)
                .add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
            listeners.toList().forEach {
                it.onMediaItemTransition(items.getOrNull(index), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
                it.onEvents(player, events)
            }
        }

        fun fail(code: Int, cause: IOException = IOException()) {
            listeners.toList().forEach { it.onPlayerError(PlaybackException("Media failed", cause, code)) }
        }

        fun failHttp(status: Int, headers: Map<String, List<String>>, body: ByteArray = byteArrayOf()) {
            val spec = DataSpec(Uri.parse(items[index].song().audioUrl))
            val error = HttpDataSource.InvalidResponseCodeException(status, "Media failed", null, headers, spec, body)
            listeners.toList().forEach { it.onPlayerError(PlaybackException("Media failed", error, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)) }
        }
    }
}
