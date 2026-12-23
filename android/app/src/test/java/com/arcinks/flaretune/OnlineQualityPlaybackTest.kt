package com.arcinks.flaretune

import android.app.Application
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.playback.AudioPlaybackPreferences
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.playback.item
import com.arcinks.flaretune.playback.refreshedSourceUris
import com.arcinks.flaretune.playback.rewriteQueuedMediaItems
import com.arcinks.flaretune.playback.song
import com.arcinks.flaretune.playback.withOnlineQuality
import com.arcinks.flaretune.model.withOnlineAudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class OnlineQualityPlaybackTest {
    private fun song(id: String, source: String? = "kugou", url: String = "https://music.example/media/$id.mp3?token=abc") =
        Song(id, id, "Singer", "Album", 40.0, url, language = "en", source = source)

    @Test fun externalMediaItemsCarryTheTierWhileStoredAudioUrlStaysClean() {
        val external = song("trk_kugou_1")
        val high = external.item(OnlineAudioQuality.HIGH)
        assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=high",
            high.localConfiguration!!.uri.toString())
        assertEquals(external, high.song())

        val lossless = external.item(OnlineAudioQuality.LOSSLESS)
        assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=lossless",
            lossless.localConfiguration!!.uri.toString())
        assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc", lossless.song().audioUrl)

        val standard = lossless.withOnlineQuality(OnlineAudioQuality.STANDARD)!!
        assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=standard",
            standard.localConfiguration!!.uri.toString())
        assertEquals(external, standard.song())
        assertNull(standard.withOnlineQuality(OnlineAudioQuality.STANDARD))

        val local = song("trk_loc_1", source = "local")
        val localItem = local.item(OnlineAudioQuality.LOSSLESS)
        assertEquals("https://music.example/media/trk_loc_1.mp3?token=abc",
            localItem.localConfiguration!!.uri.toString())
        assertEquals(local, localItem.song())
        assertNull(localItem.withOnlineQuality(OnlineAudioQuality.STANDARD))

        val legacyLocal = Song("trk_loc_2", "Title", "Singer", audioUrl = "https://music.example/media/local.mp3")
        assertEquals("https://music.example/media/local.mp3", legacyLocal.item(OnlineAudioQuality.LOSSLESS).localConfiguration!!.uri.toString())
        assertNull(MediaItem.Builder().setMediaId("no-uri").build().withOnlineQuality(OnlineAudioQuality.HIGH))
    }

    @Test fun rewritingQueueUpdatesOnlyUnplayedItemsAndLeavesTheActiveItemAlone() {
        val app = RuntimeEnvironment.getApplication()
        val player = ExoPlayer.Builder(app).build()
        try {
            val songs = listOf(song("trk_kugou_1"), song("trk_kugou_2"), song("trk_loc_3", source = "local"))
            player.setMediaItems(songs.map { it.item(OnlineAudioQuality.STANDARD) }, 1, 0L)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(1, rewriteQueuedMediaItems(player, OnlineAudioQuality.LOSSLESS))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=lossless",
                player.getMediaItemAt(0).localConfiguration!!.uri.toString())
            assertEquals("https://music.example/media/trk_kugou_2.mp3?token=abc&quality=standard",
                player.getMediaItemAt(1).localConfiguration!!.uri.toString())
            assertEquals("https://music.example/media/trk_loc_3.mp3?token=abc",
                player.getMediaItemAt(2).localConfiguration!!.uri.toString())
            assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc",
                player.getMediaItemAt(0).song().audioUrl)

            // Re-applying the same tier changes nothing, including when the active item moves.
            assertEquals(0, rewriteQueuedMediaItems(player, OnlineAudioQuality.LOSSLESS))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, rewriteQueuedMediaItems(player, OnlineAudioQuality.STANDARD))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=standard",
                player.getMediaItemAt(0).localConfiguration!!.uri.toString())
            assertEquals("https://music.example/media/trk_kugou_2.mp3?token=abc&quality=standard",
                player.getMediaItemAt(1).localConfiguration!!.uri.toString())
        } finally {
            player.release()
        }
    }

    @Test fun qualityParametersApplyOnlyToNetworkAndServerPaths() {
        val external = song("trk_kugou_1")
        assertEquals("https://music.example/media/trk_kugou_1.mp3?token=abc&quality=lossless",
            withOnlineAudioQuality("https://music.example/media/trk_kugou_1.mp3?token=abc", external, OnlineAudioQuality.LOSSLESS))
        assertEquals("http://music.example/stream.mp3?quality=standard",
            withOnlineAudioQuality("http://music.example/stream.mp3", external, OnlineAudioQuality.STANDARD))
        assertEquals("/media/tracks/trk_kugou_1?quality=lossless",
            withOnlineAudioQuality("/media/tracks/trk_kugou_1", external, OnlineAudioQuality.LOSSLESS))
        for (url in listOf("flaretune://pending/trk_kugou_1", "file:///storage/music/a.mp3", "content://media/external/audio/1")) {
            assertEquals(url, withOnlineAudioQuality(url, external, OnlineAudioQuality.LOSSLESS))
            val item = MediaItem.Builder().setMediaId(external.id).setUri(url).build()
            assertNull(item.withOnlineQuality(OnlineAudioQuality.LOSSLESS))
        }
    }

    @Test fun recoveryRefreshKeysThePlayerUriAndReappliesTheCurrentTier() {
        val previous = song("trk_kugou_1", url = "https://music.example/media/trk_kugou_1.mp3")
        val refreshed = previous.copy(audioUrl = "https://music.example/media/trk_kugou_1.mp3?v=2")
        val item = previous.item(OnlineAudioQuality.STANDARD)
        assertEquals(
            "https://music.example/media/trk_kugou_1.mp3?quality=standard" to
                "https://music.example/media/trk_kugou_1.mp3?v=2&quality=lossless",
            refreshedSourceUris(previous, refreshed, item, OnlineAudioQuality.LOSSLESS),
        )
        assertEquals(previous.audioUrl to refreshed.audioUrl,
            refreshedSourceUris(previous, refreshed, item, null))
        val pending = song("trk_kugou_1", url = "flaretune://pending/trk_kugou_1")
        val pendingItem = MediaItem.Builder().setMediaId(pending.id).setUri(pending.audioUrl).build()
        assertEquals(pending.audioUrl to pending.audioUrl,
            refreshedSourceUris(pending, pending, pendingItem, OnlineAudioQuality.HIGH))
    }

    @Test fun onlineQualityPreferencePersistsAndDefaultsToHigh() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = AudioPlaybackPreferences(app)
        assertEquals(OnlineAudioQuality.HIGH, preferences.read().onlineQuality)
        preferences.save(AudioPlaybackSettings(onlineQuality = OnlineAudioQuality.LOSSLESS))
        assertEquals(OnlineAudioQuality.LOSSLESS, AudioPlaybackPreferences(app).read().onlineQuality)
        preferences.save(AudioPlaybackSettings(onlineQuality = OnlineAudioQuality.STANDARD))
        assertEquals(OnlineAudioQuality.STANDARD, AudioPlaybackPreferences(app).read().onlineQuality)
    }
}
