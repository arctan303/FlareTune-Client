package com.arcinks.flaretune

import androidx.media3.common.MediaItem
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.item
import com.arcinks.flaretune.playback.song
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SongRelationsTest {
    private val external = Song("yt:abcdefghijk", "Same song", "Britney Spears", "Album one", 212.0,
        "https://music.example/media/fresh?signature=temporary", "https://music.example/media/cover?signature=temporary", "en",
        "youtube", listOf(SongArtist("yt:artist:UCbritney", "Britney Spears")), "yt:artist:UCbritney", "yt:album:MPREb_one")
    private val identity = HistoryIdentity("https://music.example", "listener")
    private class Memory : HistoryStorage {
        val values = mutableMapOf<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
        fun stripRelations() {
            values.replaceAll { _, raw ->
                val root = JSONObject(raw)
                fun clean(rows: JSONArray?) { if (rows != null) repeat(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    SONG_RELATION_KEYS.forEach(row::remove)
                } }
                clean(root.optJSONArray("entries")); clean(root.optJSONArray("entities")); clean(root.optJSONArray("songs"))
                root.optJSONObject("spotlight")?.let { clean(it.optJSONArray("songs")) }
                root.toString()
            }
        }
    }

    @Test fun opaqueRelationsWorkUniformlyEvenWhenSourceIsHidden() {
        assertEquals("yt:artist:UCbritney", external.relatedArtists().single().id)
        assertEquals("yt:album:MPREb_one", external.relatedAlbum()!!.id)
        assertEquals("yt:artist:UCbritney", external.copy(source = null).relatedArtists().single().id)
        assertEquals("yt:album:MPREb_one", external.copy(source = null).relatedAlbum()!!.id)
        val missingIds = external.copy(artists = listOf(SongArtist(name = "Britney Spears")), artistId = null, albumId = null)
        assertNull(missingIds.relatedArtists().single().id)
        assertNull(missingIds.relatedAlbum())
        assertEquals("yt:album:MPREb_one", external.copy(album = "").relatedAlbum()!!.id)
    }

    @Test fun localAlbumKeepsItsSourceWhenOpenedFromAYouTubeTrack() {
        val song = Song("trk_youtube_abcdefghijk", "Track", album = "Edition", audioUrl = "",
            source = "youtube", albumId = "alb_loc_11455ea840b94b559da20bf7a7fc3398")
        val album = requireNotNull(song.relatedAlbum())
        assertEquals("local", album.source)
        assertEquals(song.albumId, album.id)
        assertEquals("youtube", song.source)
    }

    @Test fun youTubeAlbumKeepsItsSourceWhenOpenedFromALocalTrack() {
        val song = Song("trk_loc_one", "Track", album = "Edition", audioUrl = "", source = "local")
        for (id in listOf("alb_youtube_MPREb_release", "yt:album:MPREb_release")) {
            val album = requireNotNull(song.copy(albumId = id).relatedAlbum())
            assertEquals("youtube", album.source)
            assertEquals(id, album.id)
        }
    }

    @Test fun unknownAlbumReferencesKeepTheOriginalSourceFallback() {
        val song = Song("legacy", "Track", audioUrl = "", source = "archive", albumId = "alb_opaque")
        for (id in listOf("alb_opaque", "alb_youtube_", "edition_alb_loc_other")) {
            val album = requireNotNull(song.copy(albumId = id).relatedAlbum())
            assertEquals("archive", album.source)
            assertEquals(id, album.id)
        }
        assertNull(song.copy(source = null).relatedAlbum()!!.source)
        assertNull(song.copy(albumId = null).relatedAlbum())
        assertNull(song.copy(albumId = "../invalid").relatedAlbum())
    }

    @Test fun orderedCreditsKeepEachSourceEvenIfTheRecordingComesFromAnotherSource() {
        val references = listOf(SongArtist("main", "周杰伦", "local"), SongArtist("guest", "Guest", "youtube"))
        val song = external.copy(artists = references, artistId = "main")
        assertEquals(listOf("main", "guest"), song.relatedArtists().map { it.id })
        assertEquals(listOf("local", "youtube"), song.relatedArtists().map { it.source })
        val stored = JSONObject().putSongRelations(song.id, song.relations)
        assertEquals(song.relations, stored.readSongRelations(song.id))
        assertFalse(validSongRelations(song.id, song.relations.copy(artists = listOf(SongArtist("a", "A", "../invalid")))))
    }

    @Test fun splitNamesServeAsFallbackWhenNoOpaqueArtistIdIsProvided() {
        val local = Song("local", "Song", "Singer A / Singer B", "Album", audioUrl = "")
        assertEquals(listOf("Singer A", "Singer B"), local.relatedArtists().map { it.name })
        assertTrue(local.relatedArtists().all { it.id == null })
        assertNull(local.relatedAlbum())
        assertEquals("alb_opaque", local.copy(albumId = "alb_opaque").relatedAlbum()!!.id)
        assertEquals("alb_any", local.copy(albumId = "alb_any").relatedAlbum()!!.id)
    }

    @Test fun freshMediaAndExplicitAlbumContextMergeWithoutCrossingSongIds() {
        val fresh = external.copy(albumId = "alb_two", audioUrl = "https://music.example/media/renewed")
        assertEquals("alb_two", mergeSongRelations(fresh, external).albumId)
        assertEquals("yt:album:MPREb_one", mergeSongRelations(fresh, external, preferPrevious = true).albumId)
        assertEquals(fresh.audioUrl, mergeSongRelations(fresh, external, preferPrevious = true).audioUrl)
        assertEquals(fresh.coverUrl, mergeSongRelations(fresh, external, preferPrevious = true).coverUrl)
        assertEquals(external.artists, mergeSongRelations(fresh.copy(artists = emptyList()), external).artists)
        assertNull(mergeSongRelations(fresh.copy(id = "trk_other", albumId = null), external).albumId)
        assertEquals(fresh, mergeSongRelations(fresh, external.copy(id = "other")))
    }

    @Test fun mediaSessionRoundTripRetainsRelationsAndAcceptsLegacyItems() {
        assertEquals(external, external.item().song())
        val legacy = MediaItem.Builder().setMediaId("yt:abcdefghijk").build().song()
        assertEquals(SongRelations(), legacy.relations)
        assertTrue(legacy.relatedArtists().isEmpty())
    }

    @Test fun safeRelationCodecPreservesOpaqueIdsAndRejectsMalformedValues() {
        val row = JSONObject().put("source", "youtube").put("artistId", "yt:artist:UCbritney")
            .put("artists", JSONArray().put(JSONObject().put("id", "yt:artist:UCbritney").put("name", "Britney Spears")
                .put("ignored_url", "https://private.example")))
            .put("albumId", "yt:album:MPREb_one")
        val links = row.readSongRelations(external.id)
        assertEquals(external.relations, links)
        val safe = JSONObject().putSongRelations(external.id, links).toString()
        assertFalse(safe.contains("ignored_url")); assertFalse(safe.contains("private.example"))
        listOf(row.toString().replace("yt:album:MPREb_one", ".."),
            row.toString().replace("yt:artist:UCbritney", " bad\ncontrol ")).forEach { raw ->
            try { JSONObject(raw).readSongRelations(external.id); fail("Invalid relation ID accepted") }
            catch (_: IllegalArgumentException) { }
        }
        val tooMany = JSONObject().put("artists", JSONArray(List(51) { JSONObject().put("name", "Singer") }))
        try { tooMany.readSongRelations("local"); fail("Unbounded artists accepted") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun queueHistorySearchAndDiscoveryPreserveSafeRelationsAndReadLegacySnapshots() {
        val disk = Memory()
        val queue = JsonPlaybackQueueStore(disk)
        val entry = metadataEntry(external)
        queue.write(identity, SavedPlaybackQueue(listOf(entry), 0, 1234))
        assertEquals(external.relations, queue.read(identity)!!.entries.single().toSong().relations)
        val history = JsonPlaybackHistoryStore(disk)
        history.write(identity, listOf(HistoryEntry(external.id, external.title, external.artist, external.album,
            external.durationSeconds, external.language, 1, external.relations)))
        assertEquals(external.relations, history.read(identity).single().toSong().relations)
        val search = SearchHistoryStore(disk)
        search.addEntity(identity, SearchEntity.fromSong(external))
        assertEquals(external.relations, search.load(identity).entities.single().toSong().relations)
        val discovery = DiscoveryCache(disk)
        discovery.saveDaily(identity, "2026-11-13", listOf(external))
        assertEquals(external.relations, discovery.load(identity)!!.songs.single().toSong().relations)
        disk.values.values.forEach { raw ->
            assertFalse(raw.contains("signature")); assertFalse(raw.contains("https://music.example/media"))
            assertFalse(raw.contains("audio_url")); assertFalse(raw.contains("cover_url"))
            assertFalse(raw.contains("Cookie")); assertFalse(raw.contains("csrf")); assertFalse(raw.contains("resultRef"))
        }
        disk.stripRelations()
        assertEquals(SongRelations(), queue.read(identity)!!.entries.single().relations)
        assertEquals(SongRelations(), history.read(identity).single().relations)
        assertEquals(SongRelations(), search.load(identity).entities.single().relations)
        assertEquals(SongRelations(), discovery.load(identity)!!.songs.single().relations)
        assertNull(queue.read(identity.copy(accountId = "other")))
        assertTrue(history.read(identity.copy(accountId = "other")).isEmpty())
    }
}
