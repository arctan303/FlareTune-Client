package com.arcinks.flaretune

import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.ArtistGroupMember
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.artistPageLibraryRef
import com.arcinks.flaretune.model.canonicalDisplay
import com.arcinks.flaretune.model.editOnlineQualityParam
import com.arcinks.flaretune.model.isGroupArtistId
import com.arcinks.flaretune.model.isLocalSource
import com.arcinks.flaretune.model.libraryRef
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.model.stripOnlineAudioQuality
import com.arcinks.flaretune.model.withOnlineAudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSourceModelTest {
    @Test fun onlineQualityWireValuesAndFallbackMatchTheServerContract() {
        assertEquals(listOf("standard", "high", "lossless"), OnlineAudioQuality.entries.map { it.wire })
        assertEquals(OnlineAudioQuality.HIGH, OnlineAudioQuality.DEFAULT)
        assertEquals(OnlineAudioQuality.LOSSLESS, OnlineAudioQuality.fromWire(" LOSSLESS "))
        assertEquals(OnlineAudioQuality.STANDARD, OnlineAudioQuality.fromWire("standard"))
        assertEquals(OnlineAudioQuality.HIGH, OnlineAudioQuality.fromWire("ultra"))
        assertEquals(OnlineAudioQuality.HIGH, OnlineAudioQuality.fromWire(null))
    }

    @Test fun qualityQueryEditingPreservesOtherParamsFragmentsAndLocalSources() {
        assertEquals(
            "https://music.example/media/a.mp3?token=x&quality=lossless#t=5",
            editOnlineQualityParam("https://music.example/media/a.mp3?token=x#t=5", "lossless"),
        )
        assertEquals(
            "https://music.example/media/a.mp3?quality=standard",
            editOnlineQualityParam("https://music.example/media/a.mp3?quality=high", "standard"),
        )
        assertEquals(
            "https://music.example/media/a.mp3?token=x",
            stripOnlineAudioQuality("https://music.example/media/a.mp3?quality=high&token=x"),
        )
        assertEquals(
            "https://music.example/media/a.mp3",
            stripOnlineAudioQuality("https://music.example/media/a.mp3?quality=high"),
        )
        assertEquals("/media/tracks/1?quality=high", editOnlineQualityParam("/media/tracks/1", "high"))
        assertEquals("", editOnlineQualityParam("", "high"))

        val external = Song("trk_kugou_1", "Song", "Artist", "Album", 40.0,
            "https://music.example/media/a.mp3?token=x", source = "kugou")
        assertEquals(
            "https://music.example/media/a.mp3?token=x&quality=lossless",
            withOnlineAudioQuality(external.audioUrl, external, OnlineAudioQuality.LOSSLESS),
        )
        assertEquals(external.audioUrl, withOnlineAudioQuality(external.audioUrl, external.copy(source = "local"), OnlineAudioQuality.LOSSLESS))
        assertEquals(external.audioUrl, withOnlineAudioQuality(external.audioUrl, external.copy(source = "r2"), OnlineAudioQuality.LOSSLESS))
        assertEquals(external.audioUrl, withOnlineAudioQuality(external.audioUrl, external.copy(source = null, id = "trk_loc_9"), OnlineAudioQuality.LOSSLESS))
        assertEquals(
            "https://music.example/media/a.mp3?token=x&quality=high",
            withOnlineAudioQuality(external.audioUrl, external.copy(source = null, id = "trk_youtube_9"), OnlineAudioQuality.HIGH),
        )
        assertEquals("", withOnlineAudioQuality("", external, OnlineAudioQuality.HIGH))

        assertFalse(external.isLocalSource())
        assertTrue(external.copy(source = "LOCAL").isLocalSource())
        assertTrue(external.copy(source = null, id = "trk_loc_abc").isLocalSource())
        assertFalse(external.copy(source = null, id = "trk_kugou_abc").isLocalSource())
    }

    @Test fun unifiedEntityIdsDeriveSourceHintsWithoutClaimingGroupsOrLegacyNames() {
        assertEquals("local", sourceFromEntityId("trk_loc_1"))
        assertEquals("local", sourceFromEntityId("art_loc_phoenix"))
        assertEquals("kugou", sourceFromEntityId("trk_kugou_01"))
        assertEquals("youtube", sourceFromEntityId("alb_youtube_MPREb_release"))
        assertEquals("youtube", sourceFromEntityId("yt:album:MPREb_release"))
        assertEquals("future-provider", sourceFromEntityId("art_future-provider_x"))
        assertNull(sourceFromEntityId("alb_youtube_"))
        assertNull(sourceFromEntityId("art_grp_abc123"))
        assertNull(sourceFromEntityId("edition_alb_loc_other"))
        assertNull(sourceFromEntityId("legacy"))
        assertNull(sourceFromEntityId(null))
        assertTrue(isGroupArtistId("art_grp_abc123"))
        assertFalse(isGroupArtistId("art_loc_abc123"))
        assertFalse(isGroupArtistId(null))
    }

    @Test fun groupArtistPinsTargetTheGroupWhileFilteredPagesPinTheMember() {
        val group = ArtistGroup(
            id = "art_grp_1",
            name = "周杰伦",
            sources = listOf("local", "kugou"),
            members = listOf(
                ArtistGroupMember(id = "art_loc_1", source = "local", sourceId = "loc-1", name = "周杰伦"),
                ArtistGroupMember(id = "art_kugou_1", source = "kugou", sourceId = "kg-1", name = "周杰伦"),
            ),
        )
        val groupArtist = Artist("周杰伦", id = "art_grp_1", canonicalArtistId = "art_grp_1",
            canonicalSource = "local", merged = true, sources = listOf("local", "kugou"))
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_grp_1", null), groupArtist.libraryRef())
        assertEquals("art_grp_1", groupArtist.canonicalDisplay().id)
        assertNull(groupArtist.canonicalDisplay().source)
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_grp_1", null), artistPageLibraryRef(groupArtist, group, ""))
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_kugou_1", "kugou"), artistPageLibraryRef(groupArtist, group, "kugou"))
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_loc_1", "local"), artistPageLibraryRef(groupArtist, group, "local"))
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_grp_1", null), artistPageLibraryRef(groupArtist, group, "missing"))

        val member = Artist("周杰伦", id = "art_kugou_1", source = "kugou")
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_kugou_1", "kugou"), member.libraryRef())
        assertEquals(LibraryItemRef(LibraryItemKind.ARTIST, "art_kugou_1", "kugou"), artistPageLibraryRef(member, group, "kugou"))

        val legacy = Artist("周杰伦", id = "old-channel", source = "youtube",
            canonicalArtistId = "main-artist", canonicalSource = "local")
        assertEquals("main-artist", legacy.canonicalDisplay().id)
        assertEquals("local", legacy.canonicalDisplay().source)
    }
}
