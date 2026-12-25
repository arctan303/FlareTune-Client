package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Host HTTP contracts only; every request targets a local TLS fixture. */
class HostMusicApiContractsTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var network: SessionNetwork
    private lateinit var api: FlareTuneApi
    private val cookie = "H".repeat(43)

    @Before fun setup() {
        val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1").addSubjectAlternativeName("::1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
        api = FlareTuneApi(network)
        server.enqueue(response(member(JSONObject().put("authenticated", true).put("csrfToken", "host-csrf").put("mustChangePassword", false)
            .put("user", JSONObject().put("accountId", "host-account").put("username", "listener"))))
            .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=$cookie; Path=/; Secure; HttpOnly; Max-Age=3600"))
        api.login("listener", "fixture-only"); take()
    }    @After fun teardown() { network.retire(); server.shutdown(); base.dispatcher.executorService.shutdownNow(); base.connectionPool.evictAll() }
    private fun response(body: JSONObject, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body.toString())
    private fun enqueue(body: JSONObject, status: Int = 200) { server.enqueue(response(body, status)) }
    private fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS)!!
    private fun member(data: JSONObject) = JSONObject().put("ok", true).put("data", data)
    private fun catalog(data: Any) = JSONObject().put("ok", true).put("data", data)
    private fun shelf(revision: Int = 1, ids: List<String> = listOf("favorite-real", "p")) = JSONObject().put("revision", revision).put("updatedAt", 1000)
        .put("items", JSONArray(ids.map { JSONObject().put("kind", "member").put("id", it) }))
    private fun summary(id: String = "p", kind: String = "regular", revision: Int = 3) = JSONObject().put("id", id).put("source", "member")
        .put("name", if (kind == "favorite") "我的收藏" else "Playlist").put("kind", kind).put("description", "").put("songCount", 2)
        .put("revision", revision).put("previewCovers", JSONArray()).put("customCoverUrl", JSONObject.NULL).put("coverRevision", 9)
        .put("createdAt", 1000).put("updatedAt", 2000)
    private fun song(id: String, playable: Boolean = true, order: Int = 0) = JSONObject().put("id", id).put("title", id).put("artist", "Singer").put("album", "Album")
        .put("duration", 30.25).put("mediaUrl", if (playable) "/media/tracks/$id" else JSONObject.NULL).put("coverUrl", JSONObject.NULL)
        .put("language", "en").put("sortOrder", order).put("addedAt", 1000L + order)
        .put("capabilities", JSONObject().put("stream", playable).put("seek", true).put("cacheable", playable).put("offline", playable))
        .put("availability", JSONObject().put("status", if (playable) "available" else "temporarily_unavailable"))
    private fun detail(id: String = "p", kind: String = "regular") = summary(id, kind).put("tracks", JSONArray()
        .put(song("missing-audio", false, 0)).put(song("playable", true, 1)))
    private fun write(outcome: String = "applied", playlist: JSONObject = summary()) = member(JSONObject().put("outcome", outcome).put("playlist", playlist))
    private fun assertWrite(request: RecordedRequest, method: String, path: String) {
        assertEquals(method, request.method); assertEquals(path, request.requestUrl!!.encodedPath)
        assertEquals("host-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("host-csrf", request.getHeader("X-CSRF-Token")); assertEquals("FlareTune", request.getHeader("X-Requested-With"))
        assertEquals(network.address.origin, request.getHeader("Origin")); assertEquals("$SESSION_COOKIE_NAME=$cookie", request.getHeader("Cookie"))
    }

    @Test fun createUpdateAndDeleteMatchModernPayloadsAndDeleteKeepsItsJsonRevision() {
        enqueue(write().apply { getJSONObject("data").put("shelf", shelf()) }, 201)
        val created = api.createPlaylist("  Commute  ", "  Notes  ", listOf("a"), "stable-create-key")
        assertEquals("p", created.playlist.id); assertEquals(9L, created.playlist.coverRevision)
        var request = take(); assertWrite(request, "POST", "/api/account/playlists")
        val create = JSONObject(request.body.readUtf8())
        assertEquals("Commute", create.getString("name")); assertEquals("Notes", create.getString("description"))
        assertEquals("stable-create-key", create.getString("idempotencyKey")); assertEquals(listOf("a"), create.getJSONArray("trackIds").strings())
        enqueue(write("noop"))
        assertEquals("noop", api.updatePlaylist("p", 3, description = "Updated").outcome)
        request = take(); assertWrite(request, "PATCH", "/api/account/playlists/p")
        val update = JSONObject(request.body.readUtf8()); assertEquals(3L, update.getLong("expectedRevision")); assertFalse(update.has("name"))
        enqueue(member(JSONObject().put("outcome", "applied").put("deletedPlaylistId", "p").put("shelf", shelf(2, listOf("favorite-real")))))
        assertEquals("p", api.deletePlaylist("p", 3).deletedPlaylistId)
        request = take(); assertWrite(request, "DELETE", "/api/account/playlists/p")
        assertEquals(setOf("expectedRevision"), JSONObject(request.body.readUtf8()).keys().asSequence().toSet())
    }

    @Test fun reducedCatalogAndAccountSyncUseOnlyTheExpectedNetworkContracts() {
        enqueue(member(JSONObject().put("tracks", JSONArray().put(song("without-language").put("language", JSONObject.NULL)))))
        assertEquals("without-language", api.recentLibrarySongs().songs.single().id)
        assertEquals("/api/tracks?sort=recently_added&limit=16", take().path)

        enqueue(member(JSONObject().put("tracks", JSONArray())))
        api.songs("", 0, "all")
        assertNull(take().requestUrl!!.queryParameter("language"))
        enqueue(member(JSONObject().put("tracks", JSONArray())))
        api.songs("", 0, "other")
        assertEquals("other", take().requestUrl!!.queryParameter("language"))

        enqueue(member(JSONObject().put("catalogRevision", 12).put("libraryRevision", 7)))
        assertEquals(AccountSyncState(12, 7), api.syncState())
        val sync = take()
        assertEquals("/api/account/sync-state", sync.path)
        assertEquals("host-account", sync.getHeader("X-FlareTune-Expected-Account"))

        enqueue(member(JSONObject().put("revision", 1).put("groups", JSONArray())))
        assertEquals(ArtistGroupList(1, emptyList()), api.artistGroups())
        assertEquals("/api/artist-groups", take().path)
    }

    @Test fun d1QuotaDefersFurtherRequestsWithoutRetiringTheSession() {
        server.enqueue(response(JSONObject().put("error", "D1_READ_QUOTA_EXCEEDED"), 503).setHeader("Retry-After", "120"))
        val first = assertThrows(ApiFailure::class.java) { api.syncState() }
        assertTrue(first.isD1QuotaExceeded)
        assertTrue(requireNotNull(first.retryAfterMs) in 115_000L..120_000L)
        take()
        val second = assertThrows(ApiFailure::class.java) { api.recentLibrarySongs() }
        assertTrue(second.isD1QuotaExceeded)
        assertTrue(network.isActive)
        assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS))
    }

    @Test fun completeMembersSurviveMissingAudioAndReplacementNeverDropsTheirIds() {
        enqueue(member(JSONObject().put("playlist", detail())))
        val loaded = api.playlist("p"); take()
        assertEquals(listOf("missing-audio", "playable"), loaded.entries.map { it.song.id })
        assertEquals(listOf("playable"), loaded.songs.map { it.id })
        assertEquals("", loaded.entries.first().song.audioUrl)
        enqueue(write(playlist = detail()))
        val replaced = api.replacePlaylistSongs("p", loaded.entries.map { it.song.id }.reversed(), 3)
        assertNotNull(replaced.detail)
        var request = take(); assertWrite(request, "PUT", "/api/account/playlists/p/items")
        assertEquals(listOf("playable", "missing-audio"), JSONObject(request.body.readUtf8()).getJSONArray("trackIds").strings())
        enqueue(write("noop", detail()))
        api.removePlaylistSong("p", "missing-audio", 3)
        request = take(); assertWrite(request, "DELETE", "/api/account/playlists/p/items")
        val removeBody = JSONObject(request.body.readUtf8())
        assertEquals(3, removeBody.getInt("expectedRevision"))
        assertEquals(listOf("missing-audio"), removeBody.getJSONArray("trackIds").strings())

        enqueue(write("noop", detail()))
        val ids = List(500) { "track-$it" }
        api.removePlaylistSongs("p", ids, 3)
        request = take(); assertWrite(request, "DELETE", "/api/account/playlists/p/items")
        val batch = JSONObject(request.body.readUtf8())
        assertEquals(3, batch.getInt("expectedRevision"))
        assertEquals(ids, batch.getJSONArray("trackIds").strings())
    }

    @Test fun externalPlaylistMemberKeepsItsIdentityWhenCatalogEditsAreAppliedAndRemoved() {
        val id = "trk_youtube_abcd1234567"
        val original = song(id).put("source", "youtube").put("cataloged", false)
            .put("album", "").put("albumId", JSONObject.NULL).put("artistId", "art_youtube_UCabcdefgh")
        val edited = JSONObject(original.toString()).put("cataloged", true).put("language", "zh")
            .put("title", "七里香").put("artist", "周杰伦").put("artistId", "art_main")
            .put("album", "七里香").put("albumId", "alb_main")
            .put("artists", JSONArray().put(JSONObject().put("id", "art_main").put("name", "周杰伦").put("source", "local")))
        fun read(row: JSONObject): Song {
            enqueue(member(JSONObject().put("playlist", summary().put("tracks", JSONArray().put(row).put(song("local", order = 1))))))
            val list = api.playlist("p")
            val request = take()
            assertEquals("GET", request.method)
            assertEquals("host-account", request.getHeader("X-FlareTune-Expected-Account"))
            assertEquals(listOf(id, "local"), list.entries.map { it.song.id })
            return list.entries.first().song.also { assertEquals("youtube", it.source) }
        }
        val changed = read(edited)
        assertEquals("七里香", changed.title)
        assertEquals("zh", changed.language)
        assertEquals("alb_main", changed.relatedAlbum()?.id)
        assertEquals("local", changed.relatedArtists().single().source)
        val restored = read(original)
        assertEquals("Singer", restored.artist)
        assertEquals("art_youtube_UCabcdefgh", restored.artistId)
        assertNull(restored.relatedAlbum())
        assertEquals(changed.audioUrl, restored.audioUrl)
    }

    @Test fun favoriteMembershipIsTwoModernReadsAndIncludesUnplayableMembers() {
        enqueue(member(JSONObject().put("playlists", JSONArray().put(summary("favorite-real", "favorite")))))
        enqueue(member(JSONObject().put("playlist", detail("favorite-real", "favorite"))))
        val membership = api.favoriteMembership(listOf("missing-audio", "absent", "playable"))
        assertEquals("favorite-real", membership.favorite.id)
        assertEquals(setOf("missing-audio", "playable"), membership.songIds)
        assertEquals("/api/account/playlists", take().path)
        assertEquals("/api/account/playlists/favorite-real", take().path)
    }

    @Test fun partialPrivateLibraryPayloadsCannotConfirmDeletesOrEmptyCollections() {
        enqueue(member(JSONObject().put("playlists", JSONArray())))
        assertEquals(emptyList<PlaylistSummary>(), api.playlists())
        take()
        enqueue(member(JSONObject().put("playlist", summary().put("tracks", JSONArray().put(song("only-page"))).put("hasMore", true))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.playlist("p") }.failure)
        take()
        enqueue(member(JSONObject().put("revision", 4).put("items", JSONArray()).put("partial", true)))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.personalLibrary() }.failure)
        take()

        enqueue(member(JSONObject().put("playlists", JSONArray())))
        assertEquals(emptyList<PlaylistSummary>(), api.playlists())
        take()
        enqueue(member(JSONObject().put("revision", 5).put("items", JSONArray())))
        assertEquals(PersonalLibrary(5, emptyList()), api.personalLibrary())
        take()
    }

    @Test fun partialAppendRemainsTypedAndAllFiftyTargetsAreSupported() {
        enqueue(member(JSONObject().put("outcome", "applied").put("addedTrackIds", JSONArray().put("s"))
            .put("noopTrackIds", JSONArray()).put("revision", 4)))
        enqueue(JSONObject().put("ok", false).put("error", "REVISION_CONFLICT").put("message", "conflict")
            .put("details", JSONObject().put("playlist", summary("favorite-real", "favorite", revision = 8))), 409)
        val result = api.addPlaylistSongs(listOf(PlaylistTarget("p", 3), PlaylistTarget("favorite-real", 7)), listOf("s"))
        assertEquals("partial", result.outcome); assertEquals("REVISION_CONFLICT", result.results.last().error)
        assertEquals(8L, result.results.last().revision)
        val firstReq = take(); assertWrite(firstReq, "POST", "/api/account/playlists/p/items")
        assertEquals(3, JSONObject(firstReq.body.readUtf8()).getInt("expectedRevision"))
        val secondReq = take(); assertWrite(secondReq, "POST", "/api/account/playlists/favorite-real/items")
        assertEquals(7, JSONObject(secondReq.body.readUtf8()).getInt("expectedRevision"))
        val targets = (0 until 50).map { PlaylistTarget("p-$it", 0) }
        targets.forEach { _ ->
            enqueue(member(JSONObject().put("outcome", "noop").put("addedTrackIds", JSONArray())
                .put("noopTrackIds", JSONArray().put("s")).put("revision", 0)))
        }
        assertEquals(50, api.addPlaylistSongs(targets, listOf("s")).results.size)
        repeat(50) { take() }
    }

    @Test fun conflictSnapshotsMissingIdsAndFavoriteRestrictionsKeepHttpCodesWithoutLoggingOut() {
        enqueue(JSONObject().put("ok", false).put("error", "REVISION_CONFLICT").put("message", "conflict")
            .put("details", JSONObject().put("playlist", summary(revision = 8)).put("shelf", shelf(5))), 409)
        val conflict = assertThrows(ApiFailure::class.java) { api.updatePlaylist("p", 3, name = "New") }
        assertEquals(409, conflict.httpStatus); assertEquals("REVISION_CONFLICT", conflict.code)
        assertEquals(8L, conflict.details!!.playlist!!.revision); assertEquals(5L, conflict.details!!.shelf!!.revision); take()
        enqueue(JSONObject().put("ok", false).put("error", "SONG_NOT_FOUND").put("message", "missing")
            .put("details", JSONObject().put("missingTrackIds", JSONArray().put("gone"))), 404)
        assertEquals(listOf("gone"), assertThrows(ApiFailure::class.java) { api.replacePlaylistSongs("p", listOf("gone"), 3) }.details!!.missingSongIds); take()
        enqueue(JSONObject().put("ok", false).put("error", "FAVORITE_DELETE_FORBIDDEN").put("message", "forbidden"), 409)
        assertEquals("FAVORITE_DELETE_FORBIDDEN", assertThrows(ApiFailure::class.java) { api.deletePlaylist("favorite-real", 3) }.code)
        assertTrue(network.isActive)
    }

    @Test fun shelfUsesItsOwnRevisionAndFullOrderedMemberPermutation() {
        val libraryItems = JSONArray()
            .put(JSONObject().put("kind", "playlist").put("id", "favorite-real"))
            .put(JSONObject().put("kind", "playlist").put("id", "p"))
        enqueue(member(JSONObject().put("revision", 1).put("items", libraryItems)))
        assertEquals(1L, api.playlistShelf().revision); assertEquals("/api/account/library", take().path)
        enqueue(member(JSONObject().put("revision", 1).put("items", libraryItems)))
        val reordered = JSONArray()
            .put(JSONObject().put("kind", "playlist").put("id", "p"))
            .put(JSONObject().put("kind", "playlist").put("id", "favorite-real"))
        enqueue(member(JSONObject().put("revision", 2).put("items", reordered)))
        val result = api.updatePlaylistShelf(listOf(ShelfItem("p"), ShelfItem("favorite-real")), 1)
        assertEquals(listOf("p", "favorite-real"), result.shelf.items.map { it.id })
        assertEquals("/api/account/library", take().path)
        val request = take(); assertWrite(request, "PUT", "/api/account/library")
        val body = JSONObject(request.body.readUtf8()); assertEquals(1, body.getInt("expectedRevision"))
        assertEquals("playlist", body.getJSONArray("items").getJSONObject(0).getString("kind"))
    }

    private fun libraryEntry(ref: LibraryItemRef, title: String = ref.id) = JSONObject()
        .put("kind", ref.kind.wire).put("id", ref.id)
        .apply { ref.source?.let { put("source", it) } }
        .put("title", title).put("addedAt", 1_000L)

    private fun mixedLibrary(revision: Long, vararg items: JSONObject) =
        member(JSONObject().put("revision", revision).put("items", JSONArray(items.toList())))

    @Test fun personalLibraryMutationsKeepMixedKeysAndUseAuthenticatedWrites() {
        val playlist = LibraryItemRef(LibraryItemKind.PLAYLIST, "shared-id")
        val artist = LibraryItemRef(LibraryItemKind.ARTIST, "Shared-ID")
        val album = LibraryItemRef(LibraryItemKind.ALBUM, "opaque-album-id", source = "youtube")
        val alias = artist.copy(source = "local")
        enqueue(mixedLibrary(1, libraryEntry(playlist), libraryEntry(artist)))
        val initial = api.personalLibrary()!!
        assertTrue(initial.hasItem(alias))
        assertFalse(initial.hasItem(album))
        assertEquals(2, initial.items.map { it.ref.key }.distinct().size)
        assertEquals("/api/account/library", take().path)
        enqueue(mixedLibrary(2, libraryEntry(playlist), libraryEntry(artist), libraryEntry(album).put("coverUrl", "/media/covers/a.jpg")))
        val saved = api.setLibraryItemSaved(album, true)
        val add = take(); assertWrite(add, "PUT", "/api/account/library")
        val addBody = JSONObject(add.body.readUtf8())
        assertEquals("add", addBody.getString("action"))
        assertEquals("youtube", addBody.getJSONObject("item").getString("source"))
        assertEquals(server.url("/media/covers/a.jpg").toString(), saved.items.last().coverUrl)
        val refs = listOf(album, playlist, artist)
        enqueue(mixedLibrary(3, *refs.map { libraryEntry(it) }.toTypedArray()))
        assertEquals(refs, api.updatePersonalLibraryOrder(refs, saved.revision).items.map { it.ref })
        val write = take(); assertWrite(write, "PUT", "/api/account/library")
        val body = JSONObject(write.body.readUtf8())
        assertEquals(2L, body.getLong("expectedRevision"))
        assertEquals(listOf("album", "playlist", "artist"), refs.indices.map {
            body.getJSONArray("items").getJSONObject(it).getString("kind")
        })
        enqueue(mixedLibrary(4, libraryEntry(album), libraryEntry(playlist)))
        val removed = api.setLibraryItemSaved(alias, false)
        assertFalse(removed.hasItem(artist))
        val remove = take(); assertWrite(remove, "PUT", "/api/account/library")
        val removeBody = JSONObject(remove.body.readUtf8())
        assertEquals("remove", removeBody.getString("action"))
        assertEquals("Shared-ID", removeBody.getJSONObject("item").getString("id"))
    }

    @Test fun unifiedErrorEnvelopeDistinguishesNotFoundFromServerFailure() {
        enqueue(JSONObject().put("ok", false).put("error", "NOT_FOUND").put("message", "not found"), 404)
        assertNull(api.personalLibrary())
        take()
        enqueue(JSONObject().put("ok", false).put("error", "LIBRARY_MIGRATION_REQUIRED").put("message", "migration"), 503)
        assertEquals("LIBRARY_MIGRATION_REQUIRED", assertThrows(ApiFailure::class.java) { api.personalLibrary() }.code)
        take()
    }

    @Test fun duplicateLibraryKeysAndIncompleteReorderReceiptsAreRejected() {
        val one = LibraryItemRef(LibraryItemKind.ARTIST, "Singer")
        val two = one.copy(source = "local")
        enqueue(mixedLibrary(1, libraryEntry(one), libraryEntry(two)))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.personalLibrary() }.failure)
        take()
        val before = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.updatePersonalLibraryOrder(listOf(one, two), 1) }.failure)
        assertEquals(before, server.requestCount)
        enqueue(mixedLibrary(2))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.updatePersonalLibraryOrder(listOf(one), 1) }.failure)
        take()
    }

    @Test fun mutationLimitsAndUtf8BodyBudgetRejectLocallyWithoutSendingPartialWrites() {
        val before = server.requestCount
        for (work in listOf<() -> Unit>(
            { api.createPlaylist(" ") }, { api.createPlaylist("x".repeat(41)) },
            { api.replacePlaylistSongs("p", listOf("same", "same"), 3) },
            { api.replacePlaylistSongs("p", List(501) { "s-$it" }, 3) },
            { api.removePlaylistSongs("p", emptyList(), 3) },
            { api.removePlaylistSongs("p", listOf("same", "same"), 3) },
            { api.removePlaylistSongs("p", List(501) { "s-$it" }, 3) },
            { api.addPlaylistSongs(List(51) { PlaylistTarget("p-$it", 0) }, listOf("s")) },
            { api.addPlaylistSongs(List(50) { PlaylistTarget("p-$it", 0) }, List(11) { "s-$it" }) },
            { api.createPlaylist("x", songIds = List(100) { "界".repeat(235) + it }) },
            { api.updatePlaylist("p", -1, name = "New") },
        )) assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { work() }.failure)
        assertEquals(before, server.requestCount)
    }

    @Test fun artistsAlbumsAndCollectionSortUseActualHostFiltersAndSafeEncodedNames() {
        enqueue(catalog(JSONObject().put("artists", JSONArray().put(JSONObject().put("name", "A / B").put("songCount", 3).put("albumCount", 1)
            .put("photoUrl", "").put("coverUrl", "/media/covers/art.jpg"))).put("total", 1).put("hasMore", false)))
        val artists = api.artists("  A & 中  ", 20, "en", "artists/page+2")
        assertEquals(server.url("/media/covers/art.jpg").toString(), artists.artists.single().coverUrl)
        var request = take()
        assertEquals("/api/tracks/search", request.requestUrl!!.encodedPath)
        assertEquals("artists", request.requestUrl!!.queryParameter("type"))
        assertEquals("A & 中", request.requestUrl!!.queryParameter("q"))
        assertEquals("en", request.requestUrl!!.queryParameter("language"))
        assertEquals("artists/page+2", request.requestUrl!!.queryParameter("cursor"))
        assertNull(request.requestUrl!!.queryParameter("offset"))
        enqueue(catalog(JSONObject().put("id", "art_A/B").put("name", "A / B").put("songCount", 3).put("photoUrl", "").put("coverUrl", "")
            .put("tracks", JSONArray().put(song("s"))).put("nextCursor", "another-page")))
        assertTrue(api.artist("art_A/B", 2000, "artist-detail").capped)
        request = take()
        assertEquals("/api/artists/art_A%2FB", request.requestUrl!!.encodedPath)
        assertEquals("art_A/B", request.requestUrl!!.pathSegments.last())
        assertEquals("artist-detail", request.requestUrl!!.queryParameter("cursor"))
        enqueue(catalog(JSONObject().put("albums", JSONArray()).put("hasMore", false)))
        api.browseAlbums("Album & 中", 0, "all", "art_A/B", "filtered-albums")
        request = take()
        assertEquals("/api/albums", request.requestUrl!!.encodedPath)
        assertEquals("Album & 中", request.requestUrl!!.queryParameter("q")); assertEquals("art_A/B", request.requestUrl!!.queryParameter("artist")); assertNull(request.requestUrl!!.queryParameter("language"))
        assertEquals("filtered-albums", request.requestUrl!!.queryParameter("cursor"))
        repeat(2) { enqueue(catalog(JSONObject().put("tracks", JSONArray()).put("hasMore", false))) }
        api.songs("", 0, "zh", "asc"); assertEquals("asc", take().requestUrl!!.queryParameter("sort"))
        api.songs("keyword", 0, "zh", "asc"); assertNull(take().requestUrl!!.queryParameter("sort"))
    }

    @Test fun randomSpotlightAndLanguageCountsKeepRealEmptyAndSoftExclusionContracts() {
        enqueue(catalog(JSONObject().put("zh", 5).put("en", 2)))
        assertEquals(mapOf("zh" to 5, "en" to 2), api.languageCounts()); assertEquals("language", take().requestUrl!!.queryParameter("counts"))
        val untagged = song("trk_youtube_first").put("source", "youtube").put("language", JSONObject.NULL)
        enqueue(catalog(JSONObject().put("tracks", JSONArray().put(song("recent")).put(untagged))))
        val recommendations = api.randomSongs(20, listOf("recent"))
        assertEquals(listOf("recent", "trk_youtube_first"), recommendations.map { it.id })
        assertTrue(recommendations.all { it.canPlay }); assertNull(recommendations.last().language)
        assertEquals("recent", take().requestUrl!!.queryParameter("exclude"))
        enqueue(catalog(JSONObject.NULL)); assertNull(api.spotlightArtist(listOf("Singer"))); assertEquals("Singer", take().requestUrl!!.queryParameter("exclude"))
    }

    @Test fun accountHistorySnapshotsAndClearUseOneRevisionAndRetainStableIdsAndTimestamps() {
        fun facts(row: JSONObject, event: String) = row.put("playedAt", 4567L).put("playCount", 3L)
            .put("manualCount", 2L).put("lastManualAt", 4444L).put("lastEventId", event)
        fun empty(revision: Long) = JSONObject().put("revision", revision).put("tracks", JSONArray())
            .put("artists", JSONArray()).put("collections", JSONArray())
        enqueue(member(JSONObject().put("catalogRevision", 10).put("libraryRevision", 3).put("historyRevision", 7)))
        assertEquals(7L, api.syncState()?.historyRevision)
        take()
        enqueue(member(empty(7).put("tracks", JSONArray().put(facts(song("trk_one"), "song")))
            .put("artists", JSONArray().put(facts(JSONObject().put("id", "art_primary").put("name", "Artist"), "artist")))
            .put("collections", JSONArray().put(facts(JSONObject().put("kind", "album").put("id", "alb_one")
                .put("title", "Album").put("source", "youtube"), "song")))))
        val first = api.accountHistory()
        assertEquals(7L, first.revision)
        assertEquals("trk_one", first.tracks.single().item.id)
        assertEquals(4444L, first.tracks.single().lastManualAt)
        assertEquals("art_primary", first.artists.single().item.id)
        assertEquals("youtube", first.collections.single().item.source)
        assertEquals("song", first.collections.single().lastEventId)
        val get = take()
        assertEquals("GET", get.method)
        assertEquals("/api/account/history", get.path)
        enqueue(member(empty(8)))
        assertEquals(8L, api.removeAccountHistory(HistoryKind.ALBUM, listOf("alb_one"), first.revision).revision)
        val delete = take()
        assertWrite(delete, "DELETE", "/api/account/history")
        val body = JSONObject(delete.body.readUtf8())
        assertEquals("album", body.getString("kind"))
        assertEquals("alb_one", body.getJSONArray("ids").getString(0))
        assertEquals(7L, body.getLong("expectedRevision"))
        val before = server.requestCount
        assertThrows(ApiFailure::class.java) { api.removeAccountHistory(HistoryKind.COLLECTION, listOf("p"), 8) }
        assertThrows(ApiFailure::class.java) { api.removeAccountHistory(HistoryKind.TRACK, emptyList(), 8) }
        assertEquals(before, server.requestCount)
        enqueue(member(empty(9).put("tracks", JSONArray().put(facts(song("trk_bad"), "event").put("manualCount", 4)))))
        assertThrows(ApiFailure::class.java) { api.accountHistory() }
        take()
    }

    @Test fun eventOriginIsExplicitAndReturnedHistoryRevisionIsIndependentOfReceiptCount() {
        val origin = ListeningOrigin("artist", "art_primary")
        enqueue(member(JSONObject().put("recorded", 1).put("acceptedEventIds", JSONArray().put("stable_event"))
            .put("historyRevision", 89)))
        val receipt = api.submitPlayEvents(listOf(PlayEvent("stable_event", "trk_one", 1234567, ListeningMode.MANUAL, origin)))
        assertEquals(89L, receipt.historyRevision)
        val row = JSONObject(take().body.readUtf8()).getJSONArray("events").getJSONObject(0)
        assertEquals("artist", row.getString("originKind"))
        assertEquals("art_primary", row.getString("originId"))
        assertEquals("manual", row.getString("mode"))
        assertThrows(ApiFailure::class.java) { api.submitPlayEvents(listOf(PlayEvent("bad", "trk_one", 1234567, origin = origin))) }
    }

    @Test fun statsAndEventReceiptsUseServerCountsMillisAndStableAcknowledgementIds() {
        val ranked = song("s", false).put("playCount", 7).put("lastPlayedAt", 1234567L)
        enqueue(member(JSONObject().put("tracks", JSONArray().put(ranked)).put("playCounts", JSONObject().put("s", 7)).put("totalPlays", 7).put("totalUniqueSongs", 1).put("topAlbums", JSONArray())))
        val stats = api.playStats(50)
        assertEquals(7L, stats.totalPlays); assertEquals(7L, stats.songs.single().playCount); assertEquals(1234567L, stats.songs.single().lastPlayedAt)
        assertFalse(stats.songs.single().song.canPlay); take()
        enqueue(member(JSONObject().put("tracks", JSONArray()).put("view", "summary").put("topAlbums", JSONArray())))
        assertTrue(api.playStats(20, true).summaryOnly); assertEquals("summary", take().requestUrl!!.queryParameter("view"))
        val recentRanked = JSONObject(ranked.toString()).put("playCount", 2).put("lastPlayedAt", 999_000_000L)
        enqueue(member(JSONObject().put("tracks", JSONArray().put(recentRanked)).put("view", "summary").put("topAlbums", JSONArray())
            .put("window", JSONObject().put("days",7).put("from",395_200_000L).put("to",1_000_000_000L))))
        val recentStats = api.playStats(30, true, 7)
        assertEquals("s", recentStats.songs.single().song.id)
        assertEquals(2L, recentStats.songs.single().playCount)
        assertEquals(7, recentStats.window?.days)
        val recentRequest = take().requestUrl!!
        assertEquals("/api/account/play-events", recentRequest.encodedPath)
        assertEquals("7", recentRequest.queryParameter("days"))
        assertEquals("summary", recentRequest.queryParameter("view"))
        assertEquals("30", recentRequest.queryParameter("limit"))
        assertThrows(ApiFailure::class.java) { api.playStats(30, true, 31) }
        val before = server.requestCount; assertEquals(0, api.submitPlayEvents(emptyList()).recorded); assertEquals(before, server.requestCount)
        enqueue(member(JSONObject().put("recorded", 1).put("acceptedEventIds", JSONArray().put("stable_event"))
            .put("deferredEventIds", JSONArray().put("deferred_event"))
            .put("rejectedEventIds", JSONArray().put("rejected_event"))))
        val receipt = api.submitPlayEvents(listOf(
            PlayEvent("stable_event", "yt:abcDEF123_4", 1234567),
            PlayEvent("deferred_event", "s2", 1234568),
            PlayEvent("rejected_event", "s3", 1234569),
        ))
        assertEquals(listOf("stable_event"), receipt.acceptedEventIds)
        assertEquals(listOf("deferred_event"), receipt.deferredEventIds)
        assertEquals(listOf("rejected_event"), receipt.rejectedEventIds)
        val request = take(); assertWrite(request, "POST", "/api/account/play-events")
        val event = JSONObject(request.body.readUtf8()).getJSONArray("events").getJSONObject(0)
        assertEquals(setOf("eventId", "trackId", "playedAt"), event.keys().asSequence().toSet()); assertEquals(1234567L, event.getLong("playedAt"))
        assertEquals("stable_event", event.getString("eventId"))
        assertEquals("trk_youtube_abcDEF123_4", event.getString("trackId"))
        assertEquals("trk_youtube_abcDEF123_4", api.storedTrackIdForResolve("yt:abcDEF123_4"))
        assertEquals("trk_loc_current", api.storedTrackIdForResolve("trk_loc_current"))
        assertNull(api.storedTrackIdForResolve("yt:artist:any"))
        assertNull(api.storedTrackIdForPlayEvent("unknown:legacy"))
    }

    @Test fun coverUploadIsRawWebpAndSlotSetClearAndDiscardUseSeparateRevision() {
        val bytes = "RIFFfixtureWEBP-fixture".toByteArray()
        enqueue(member(JSONObject().put("id", "image-1").put("url", "/api/account/images/image-1").put("width", 1024).put("height", 1024).put("byteSize", bytes.size)), 201)
        val image = api.uploadPlaylistCover(bytes)
        var request = take(); assertWrite(request, "POST", "/api/account/images/upload/playlist")
        assertEquals("image/webp", request.getHeader("Content-Type")); assertArrayEquals(bytes, request.body.readByteArray())
        enqueue(member(JSONObject().put("imageId", JSONObject.NULL).put("url", JSONObject.NULL).put("revision", 0)))
        assertEquals(0L, api.imageSlot("playlist", "p").revision); take()
        enqueue(member(JSONObject().put("imageId", "image-1").put("url", "/api/account/images/image-1").put("revision", 1)))
        assertEquals(image.url, api.setPlaylistCover("p", image.id, 0).url)
        request = take(); assertWrite(request, "PUT", "/api/account/images/slots/playlist/p")
        val set = JSONObject(request.body.readUtf8()); assertEquals(setOf("imageId", "revision"), set.keys().asSequence().toSet()); assertFalse(set.has("expectedRevision"))
        enqueue(member(JSONObject().put("imageId", JSONObject.NULL).put("url", JSONObject.NULL).put("revision", 2)))
        assertNull(api.setPlaylistCover("p", null, 1).imageId)
        request = take(); assertTrue(JSONObject(request.body.readUtf8()).isNull("imageId"))
        enqueue(JSONObject().put("ok", true).put("data", JSONObject.NULL)); api.discardUserImage("image-1")
        assertWrite(take(), "DELETE", "/api/account/images/image-1")
    }

    @Test fun privateImageUrlsAndIdentityMismatchesAreRejectedWithoutWeakeningSession() {
        enqueue(member(JSONObject().put("imageId", "image-1").put("url", "https://elsewhere.example/api/account/images/image-1").put("revision", 1)))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.imageSlot("playlist", "p") }.failure); take()
        enqueue(write(playlist = summary("other")))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.updatePlaylist("p", 3, name = "New") }.failure); take()
        val before = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.uploadPlaylistCover(ByteArray(5 * 1024 * 1024 + 1)) }.failure)
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.setPlaylistCover("../p", "image-1", 0) }.failure)
        assertEquals(before, server.requestCount)
    }

    @Test fun artistPhotoWorkspaceReadsSingleFixedPhotoAndAttributionWithoutSideEffects() {
        val id = "art_loc_phoenix"
        val attribution = JSONObject().put("source", "commons").put("credit", "Example Author")
            .put("license", "CC BY-SA 4.0").put("licenseUrl", "https://creativecommons.org/licenses/by-sa/4.0/")
            .put("pageUrl", "https://commons.wikimedia.org/wiki/File:Portrait.webp")
        val photo = JSONObject(attribution.toString()).put("url", "/media/artist-photos/$id?v=4")
            .put("width", 1024).put("height", 768).put("temporary", false)
        enqueue(member(JSONObject().put("revision", 4).put("managed", true).put("photo", photo).put("mode", "automatic")))
        val workspace = api.artistPhotoWorkspace(id)
        assertEquals(4L, workspace.revision)
        assertTrue(workspace.managed)
        assertEquals("automatic", workspace.mode)
        val read = workspace.photo!!
        assertEquals(server.url("/media/artist-photos/$id?v=4").toString(), read.url)
        assertEquals("commons", read.source)
        assertEquals(1024, read.width)
        assertEquals("Example Author", read.attribution?.credit)
        assertEquals("CC BY-SA 4.0", read.attribution?.license)
        val request = take()
        assertEquals("GET", request.method)
        assertEquals("/api/artists/$id/photos", request.requestUrl!!.encodedPath)

        enqueue(member(JSONObject().put("revision", 0).put("managed", false).put("photo", JSONObject.NULL).put("mode", JSONObject.NULL)))
        val unregistered = api.artistPhotoWorkspace("art_youtube_UCnew")
        assertEquals(0L, unregistered.revision)
        assertFalse(unregistered.managed)
        assertNull(unregistered.photo)
        assertNull(unregistered.mode)
        assertEquals("/api/artists/art_youtube_UCnew/photos", take().requestUrl!!.encodedPath)
    }

    @Test fun artistPhotoGroupIdsAreValidAndInvalidHostedUrlsAreRejected() {
        val groupId = "art_grp_01234567-89ab-cdef-0123-456789abcdef"
        enqueue(member(JSONObject().put("revision", 2).put("managed", true)
            .put("photo", JSONObject().put("url", "/media/artist-photos/$groupId?v=2").put("source", "local_album"))
            .put("mode", "manual")))
        val workspace = api.artistPhotoWorkspace(groupId)
        assertEquals(server.url("/media/artist-photos/$groupId?v=2").toString(), workspace.photo?.url)
        assertEquals("/api/artists/$groupId/photos", take().requestUrl!!.encodedPath)

        val before = server.requestCount
        for (invalid in listOf("../escape", "a".repeat(161), "bad/id")) {
            assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.artistPhotoWorkspace(invalid) }.failure)
        }
        assertEquals(before, server.requestCount)

        enqueue(member(JSONObject().put("revision", 1).put("managed", true)
            .put("photo", JSONObject().put("url", "/media/covers/not-artist-photo.jpg")).put("mode", "manual")))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.artistPhotoWorkspace("art_loc_1") }.failure)
        take()
    }

    @Test fun artistPhotoCandidatesAutomaticAndSelectMatchTheNewWriteContracts() {
        val id = "art_loc_1"
        val token = "cGF5bG9hZA.c2lnbmF0dXJl"
        enqueue(member(JSONObject().put("candidates", JSONArray().put(JSONObject().put("id", token)
            .put("url", "https://upload.wikimedia.org/portrait.jpg").put("source", "commons")
            .put("width", 1280).put("height", 720).put("credit", "Author")
            .put("pageUrl", "https://commons.wikimedia.org/wiki/File:Portrait.jpg")))))
        val candidates = api.artistPhotoCandidates(id, "  Phoenix  ")
        assertEquals(1, candidates.size)
        assertEquals(token, candidates.single().id)
        assertEquals("https://upload.wikimedia.org/portrait.jpg", candidates.single().url)
        assertEquals("commons", candidates.single().source)
        var request = take()
        assertWrite(request, "POST", "/api/artists/$id/photos/candidates")
        assertEquals("Phoenix", JSONObject(request.body.readUtf8()).getString("query"))

        enqueue(member(JSONObject().put("revision", 5).put("managed", true)
            .put("photo", JSONObject().put("url", "/media/artist-photos/$id?v=5").put("source", "commons"))
            .put("mode", "automatic").put("outcome", "updated")))
        val automatic = api.automaticArtistPhoto(id, 4L)
        assertEquals(5L, automatic.revision)
        assertEquals("updated", automatic.outcome)
        assertEquals(server.url("/media/artist-photos/$id?v=5").toString(), automatic.photo?.url)
        request = take()
        assertWrite(request, "POST", "/api/artists/$id/photos/automatic")
        val automaticBody = JSONObject(request.body.readUtf8())
        assertEquals(setOf("expectedRevision"), automaticBody.keys().asSequence().toSet())
        assertEquals(4L, automaticBody.getLong("expectedRevision"))

        enqueue(member(JSONObject().put("revision", 6).put("managed", true)
            .put("photo", JSONObject().put("url", "/media/artist-photos/$id?v=6").put("source", "commons"))
            .put("mode", "manual")))
        val selected = api.selectArtistPhoto(id, token, 5L)
        assertEquals(6L, selected.revision)
        assertEquals("manual", selected.mode)
        assertEquals(server.url("/media/artist-photos/$id?v=6").toString(), selected.photo?.url)
        request = take()
        assertWrite(request, "PUT", "/api/artists/$id/photos")
        val selectBody = JSONObject(request.body.readUtf8())
        assertEquals(setOf("candidateId", "expectedRevision"), selectBody.keys().asSequence().toSet())
        assertEquals(token, selectBody.getString("candidateId"))
        assertEquals(5L, selectBody.getLong("expectedRevision"))

        val before = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.selectArtistPhoto(id, "bad token", 5L) }.failure)
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.automaticArtistPhoto(id, -1L) }.failure)
        assertEquals(before, server.requestCount)
    }

    @Test fun artistGroupCandidatesCreateUpdateMembersAndDissolveUseExpectedRevisionContracts() {
        val groupId = "art_grp_01234567-89ab-cdef-0123-456789abcdef"
        val groupJson = JSONObject().put("id", groupId).put("name", "周杰伦")
            .put("aliases", JSONArray().put("Jay Chou")).put("coverUrl", "/media/covers/group.jpg")
            .put("sources", JSONArray().put("local").put("kugou"))
            .put("members", JSONArray()
                .put(JSONObject().put("id", "art_loc_1").put("source", "local").put("name", "周杰伦").put("position", 0))
                .put(JSONObject().put("id", "art_kugou_1").put("source", "kugou").put("name", "周杰伦").put("position", 1)))
        enqueue(member(JSONObject().put("revision", 7L).put("groups", JSONArray().put(groupJson))))
        val listed = api.artistGroups()
        assertEquals(7L, listed.revision)
        assertEquals(groupId, listed.groups.single().id)
        assertEquals(listOf("Jay Chou"), listed.groups.single().aliases)
        assertEquals(listOf("art_loc_1", "art_kugou_1"), listed.groups.single().members.map { it.id })
        val read = take()
        assertEquals("GET", read.method)
        assertEquals("/api/artist-groups", read.requestUrl!!.encodedPath)

        enqueue(member(JSONObject().put("revision", 7L).put("candidates", JSONArray().put(JSONObject()
            .put("id", "art_youtube_1").put("source", "youtube").put("name", "Jay")
            .put("coverUrl", "/media/covers/yt.jpg").put("registered", false).put("groupId", JSONObject.NULL)))))
        val candidates = api.artistGroupCandidates("周杰伦")
        assertEquals(7L, candidates.revision)
        assertEquals("art_youtube_1", candidates.candidates.single().id)
        assertFalse(candidates.candidates.single().registered)
        assertNull(candidates.candidates.single().groupId)
        val candidateRequest = take()
        assertEquals("/api/artist-groups/candidates", candidateRequest.requestUrl!!.encodedPath)
        assertEquals("周杰伦", candidateRequest.requestUrl!!.queryParameter("q"))
        assertEquals("1", candidateRequest.requestUrl!!.queryParameter("online"))

        enqueue(member(JSONObject().put("revision", 8L).put("group", groupJson)), 201)
        val created = api.createArtistGroup(7L, listOf("art_loc_1", "art_kugou_1"), "周杰伦", listOf("Jay Chou"))
        assertEquals(8L, created.revision)
        var request = take()
        assertWrite(request, "POST", "/api/artist-groups")
        var body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("expectedRevision", "memberIds", "name", "aliases"), body.keys().asSequence().toSet())
        assertEquals(7L, body.getLong("expectedRevision"))
        assertEquals(listOf("art_loc_1", "art_kugou_1"), body.getJSONArray("memberIds").strings())
        assertEquals(listOf("Jay Chou"), body.getJSONArray("aliases").strings())
        assertEquals("周杰伦", body.getString("name"))

        enqueue(member(JSONObject().put("revision", 9L).put("group", JSONObject(groupJson.toString()).put("name", "Jay Chou"))))
        val updated = api.updateArtistGroup(groupId, 8L, name = "Jay Chou", aliases = listOf("周杰伦"))
        assertEquals(9L, updated.revision)
        request = take()
        assertWrite(request, "PATCH", "/api/artist-groups/$groupId")
        body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("expectedRevision", "name", "aliases"), body.keys().asSequence().toSet())
        assertFalse(body.has("coverSourceArtistId")); assertFalse(body.has("clearCover"))
        assertEquals(listOf("周杰伦"), body.getJSONArray("aliases").strings())

        enqueue(member(JSONObject().put("revision", 10L).put("group", groupJson)), 201)
        val added = api.addArtistGroupMember(groupId, 9L, "art_youtube_1")
        assertEquals(10L, added.revision)
        request = take()
        assertWrite(request, "POST", "/api/artist-groups/$groupId/members")
        body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("expectedRevision", "artistId"), body.keys().asSequence().toSet())
        assertEquals("art_youtube_1", body.getString("artistId"))

        enqueue(member(JSONObject().put("revision", 11L).put("group", groupJson).put("dissolved", false)))
        val removed = api.removeArtistGroupMember(groupId, 10L, "art_kugou_1")
        assertEquals(11L, removed.revision)
        assertFalse(removed.dissolved)
        assertNotNull(removed.group)
        request = take()
        assertWrite(request, "DELETE", "/api/artist-groups/$groupId/members/art_kugou_1")
        body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("expectedRevision"), body.keys().asSequence().toSet())
        assertEquals(10L, body.getLong("expectedRevision"))

        enqueue(member(JSONObject().put("revision", 12L).put("group", JSONObject.NULL).put("dissolved", true)))
        val lastRemoved = api.removeArtistGroupMember(groupId, 11L, "art_loc_1")
        assertTrue(lastRemoved.dissolved); assertNull(lastRemoved.group)
        assertEquals("/api/artist-groups/$groupId/members/art_loc_1", take().requestUrl!!.encodedPath)

        enqueue(member(JSONObject().put("revision", 12L).put("dissolved", true).put("groupId", groupId).put("group", JSONObject.NULL)))
        val dissolved = api.dissolveArtistGroup(groupId, 11L)
        assertEquals(12L, dissolved.revision); assertEquals(groupId, dissolved.groupId)
        request = take()
        assertWrite(request, "DELETE", "/api/artist-groups/$groupId")
        assertEquals(11L, JSONObject(request.body.readUtf8()).getLong("expectedRevision"))

        val before = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.updateArtistGroup("art_loc_1", 1L, name = "x") }.failure)
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.addArtistGroupMember(groupId, 1L, groupId) }.failure)
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.createArtistGroup(1L, emptyList()) }.failure)
        assertEquals(before, server.requestCount)
    }

    @Test fun artistDetailAcceptsTheOldIdAndResolvesTheCanonicalDisplayWithoutAnotherRead() {
        val before = server.requestCount
        val data = JSONObject().put("id", "old-channel").put("name", "周杰伦").put("source", "youtube")
            .put("canonicalArtistId", "main-artist").put("canonicalSource", "local").put("tracks", JSONArray())
        enqueue(catalog(data))
        val entry = api.artist("old-channel", 0, null, visit = true)
        assertEquals("1", take().requestUrl!!.queryParameter("visit"))
        assertEquals("old-channel", entry.artist.id)
        assertEquals("main-artist", entry.artist.canonicalDisplay().id)
        assertEquals("local", entry.artist.canonicalDisplay().source)
        assertEquals(before + 1, server.requestCount)
        enqueue(catalog(data))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.artist("another", 0) }.failure)
        take()
    }

    @Test fun artistVisitIsOptInForCanonicalFirstDetailOnly() {
        val local = "art_loc_phoenix"
        val youtube = "art_youtube_UCphoenix"
        fun enqueueDetail(id: String) = enqueue(catalog(JSONObject().put("id", id).put("name", "Artist")
            .put("tracks", JSONArray())))

        enqueueDetail(local)
        api.artist(local, 0, null, visit = true)
        take().also { request ->
            assertEquals("1", request.requestUrl!!.queryParameter("visit"))
            assertEquals("FlareTune", request.getHeader("X-Requested-With"))
            assertEquals(server.url("/").toString().removeSuffix("/"), request.getHeader("Origin"))
        }
        enqueueDetail(youtube)
        api.artist(youtube, 0, null, visit = true)
        assertEquals("1", take().requestUrl!!.queryParameter("visit"))
        enqueueDetail(local)
        api.artist(local, 50, "next", visit = true)
        take().let { request ->
            assertEquals("next", request.requestUrl!!.queryParameter("cursor"))
            assertNull(request.requestUrl!!.queryParameter("visit"))
            assertNull(request.getHeader("X-Requested-With"))
            assertNull(request.getHeader("Origin"))
        }
        enqueueDetail(youtube)
        api.artistCoverById(youtube)
        take().requestUrl!!.let { url ->
            assertEquals("1", url.queryParameter("limit"))
            assertNull(url.queryParameter("visit"))
        }
        enqueueDetail(local)
        api.artist(local, 0, null)
        assertNull(take().requestUrl!!.queryParameter("visit"))
    }

    @Test fun youTubeArtistCoverUsesTheExistingDetailRouteWithOneTrack() {
        val id = "art_youtube_UCfixture"
        val cover = "/media/covers/youtube?url=https%3A%2F%2Fi.ytimg.com%2Fartist.webp"
        enqueue(catalog(JSONObject().put("id", id).put("name", "Provider Artist").put("source", "youtube").put("coverUrl", cover)))
        assertEquals(server.url(cover).toString(), api.artistCoverById(id))
        val url = take().requestUrl!!
        assertEquals("/api/artists/$id", url.encodedPath)
        assertEquals(setOf("limit"), url.queryParameterNames)
        assertEquals("1", url.queryParameter("limit"))
    }

    @Test fun languageCountsSupportIncludeUntaggedOptInAndUntaggedSongFilter() {
        enqueue(catalog(JSONObject().put("zh", 5).put("en", 4).put("untagged", 3)))
        val withUntagged = api.languageCounts(includeUntagged = true)
        assertEquals(mapOf("zh" to 5, "en" to 4, "untagged" to 3), withUntagged)
        val firstUrl = take().requestUrl!!
        assertEquals("/api/tracks", firstUrl.encodedPath)
        assertEquals("language", firstUrl.queryParameter("counts"))
        assertEquals("1", firstUrl.queryParameter("includeUntagged"))

        enqueue(catalog(JSONObject().put("zh", 5).put("en", 4)))
        val defaultCounts = api.languageCounts(includeUntagged = false)
        assertEquals(mapOf("zh" to 5, "en" to 4), defaultCounts)
        val secondUrl = take().requestUrl!!
        assertEquals("language", secondUrl.queryParameter("counts"))
        assertNull(secondUrl.queryParameter("includeUntagged"))

        enqueue(catalog(JSONObject().put("tracks", JSONArray().put(song("u-1").put("language", JSONObject.NULL))).put("hasMore", false)))
        val untaggedPage = api.songs(query = "", offset = 0, language = "untagged", sort = "desc")
        assertEquals(listOf("u-1"), untaggedPage.songs.map { it.id })
        val songUrl = take().requestUrl!!
        assertEquals("untagged", songUrl.queryParameter("language"))
        assertEquals("desc", songUrl.queryParameter("sort"))
    }

    @Test fun multiSourceSourcesArtistDetailCarriesTopLevelGroupFields() {
        enqueue(catalog(JSONObject().put("sources", JSONArray()
            .put(JSONObject().put("id", "local").put("displayName", "本机").put("isExternal", false)
                .put("status", "ready").put("connected", true))
            .put(JSONObject().put("id", "kugou").put("displayName", "酷狗音乐").put("isExternal", true)
                .put("status", "connected").put("connected", true)))))
        val sources = api.sources()
        assertEquals(listOf("local", "kugou"), sources.map { it.id })
        assertEquals("酷狗音乐", sources.last().displayName)
        assertTrue(sources.last().isExternal)
        assertEquals("/api/sources", take().path)

        val groupPhoto = JSONObject().put("url", "/media/artist-photos/art_grp_1?v=9").put("source", "local_album")
        enqueue(catalog(JSONObject().put("id", "art_kugou_1").put("name", "周杰伦").put("source", "kugou")
            .put("canonicalArtistId", "art_grp_1").put("canonicalSource", JSONObject.NULL).put("merged", true)
            .put("coverUrl", "/media/artist-photos/art_grp_1?v=9")
            .put("aliases", JSONArray().put("Jay Chou")).put("sources", JSONArray().put("local").put("kugou"))
            .put("photo", groupPhoto).put("tracks", JSONArray())
            .put("members", JSONArray()
                .put(JSONObject().put("id", "art_loc_1").put("source", "local").put("sourceId", "loc-1")
                    .put("name", "周杰伦").put("position", 0))
                .put(JSONObject().put("id", "art_kugou_1").put("source", "kugou").put("sourceId", "kg-1")
                    .put("name", "周杰伦").put("coverUrl", "/media/covers/kg.jpg").put("position", 1)))))
        val detail = api.artist("art_kugou_1", 0, null, visit = false, source = "kugou")
        val request = take()
        assertEquals("/api/artists/art_kugou_1", request.requestUrl!!.encodedPath)
        assertEquals("kugou", request.requestUrl!!.queryParameter("source"))
        assertEquals("50", request.requestUrl!!.queryParameter("limit"))
        assertNull(request.requestUrl!!.queryParameter("visit"))
        assertEquals("art_grp_1", detail.artist.canonicalArtistId)
        assertEquals("周杰伦", detail.artist.name)
        assertEquals(server.url("/media/artist-photos/art_grp_1?v=9").toString(), detail.artist.coverUrl)
        assertEquals("local_album", detail.artist.photo?.source)
        assertEquals(listOf("Jay Chou"), detail.aliases)
        assertEquals(listOf("local", "kugou"), detail.sources)
        assertEquals(listOf("art_loc_1", "art_kugou_1"), detail.members.map { it.id })
        assertEquals("kg-1", detail.members.last().sourceId)
        assertEquals(1, detail.members.last().position)
    }

    @Test fun admitTrackPostsOnlyTheTrackId() {
        enqueue(member(JSONObject().put("trackIds", JSONArray().put("trk_kugou_1"))
            .put("admitted", JSONArray().put("trk_kugou_1")).put("alreadyAdmitted", JSONArray())))
        val admitted = api.admitTrack("trk_kugou_1")
        assertEquals(TrackAdmissionResult(listOf("trk_kugou_1"), listOf("trk_kugou_1"), emptyList()), admitted)
        val request = take()
        assertWrite(request, "POST", "/api/tracks/admit")
        val body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("trackId"), body.keys().asSequence().toSet())
        assertEquals("trk_kugou_1", body.getString("trackId"))
    }

    private fun JSONArray.strings() = (0 until length()).map(::getString)
}
