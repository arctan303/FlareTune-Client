package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Same-origin TLS fixtures reproduce the actual mixed local/YT response union. */
class ExternalCatalogContractsTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var network: SessionNetwork
    private lateinit var api: FlareTuneApi
    private val cookie = "E".repeat(43)

    @Before fun setup() {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("::1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
        api = FlareTuneApi(network)
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
            .setHeader("Set-Cookie", SESSION_COOKIE_NAME + "=" + cookie + "; Path=/; Secure; HttpOnly; Max-Age=3600")
            .setBody(JSONObject().put("ok", true).put("data", JSONObject().put("authenticated", true).put("mustChangePassword", false)
                .put("csrfToken", "external-fixture-csrf").put("user", JSONObject()
                    .put("accountId", "external-fixture-account").put("username", "listener"))).toString()))
        api.login("listener", "fixture-only")
        assertEquals("/api/auth/login", server.takeRequest(5, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
    }

    @After fun teardown() {
        network.retire(); server.shutdown()
        base.dispatcher.executorService.shutdownNow(); base.connectionPool.evictAll()
    }

    private fun enqueue(data: JSONObject) = server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
        .setBody(JSONObject().put("ok", true).put("data", data).toString()))
    private fun page(field: String, rows: JSONArray) = JSONObject().put(field, rows)
        .put("total", 0).put("limit", 20).put("offset", 0).put("hasMore", false)
    private fun take() = server.takeRequest(5, TimeUnit.SECONDS)!!.also {
        assertEquals("external-fixture-account", it.getHeader("X-FlareTune-Expected-Account"))
        assertEquals(SESSION_COOKIE_NAME + "=" + cookie, it.getHeader("Cookie"))
    }
    private fun localArtist() = JSONObject().put("name", "Local").put("songCount", 7).put("albumCount", 2)
        .put("photoUrl", "").put("coverUrl", "")
    private fun remoteArtist(id: String = "art_provider_1", source: String? = "youtube") = JSONObject().put("id", id)
        .apply { if (source != null) put("source", source) }
        .put("name", "Provider artist").put("songCount", JSONObject.NULL).put("photoUrl", JSONObject.NULL)
        .put("coverUrl", JSONObject.NULL)
    private fun localAlbum() = JSONObject().put("id", "alb_local_1").put("title", "Local album")
        .put("artist", "Local").put("trackCount", 4).put("coverUrl", "")
    private fun remoteAlbum(id: String = "alb_provider_1", source: String? = "youtube") = JSONObject().put("id", id)
        .apply { if (source != null) put("source", source) }
        .put("title", "Provider album").put("artist", "Provider artist").put("coverUrl", JSONObject.NULL)
    private fun song(id: String = "trk_provider_1") = JSONObject().put("id", id).put("title", "Song")
        .put("mediaUrl", "/media/tracks/$id")

    @Test fun mixedArtistSearchPreservesOpaqueIdsOptionalSourceAndNullableCounts() {
        enqueue(page("artists", JSONArray().put(localArtist()).put(remoteArtist()).put(remoteArtist("art_hidden_source", source = null))))
        val rows = api.artists("fixture", 0).artists
        assertEquals(3, rows.size)
        assertEquals(7, rows[0].knownSongCount); assertEquals(2, rows[0].knownAlbumCount)
        assertNull(rows[0].id)
        assertEquals("art_provider_1", rows[1].id)
        assertEquals("youtube", rows[1].source)
        assertNull(rows[1].knownSongCount); assertNull(rows[1].knownAlbumCount)
        assertNull(rows[1].photoUrl)
        assertEquals("art_hidden_source", rows[2].id)
        assertNull(rows[2].source)
        assertEquals("/api/tracks/search", take().requestUrl!!.encodedPath)
    }

    @Test fun mixedAlbumSearchPreservesDistinctSourcesAndHiddenSource() {
        enqueue(page("albums", JSONArray().put(localAlbum()).put(remoteAlbum()).put(remoteAlbum("alb_kugou_1", "kugou"))))
        val rows = api.browseAlbums("fixture", 0).albums
        assertEquals(3, rows.size); assertEquals(4, rows[0].knownTrackCount)
        assertEquals("alb_provider_1", rows[1].id); assertNull(rows[1].knownTrackCount)
        assertEquals("kugou", rows[2].source)
        assertEquals("/api/tracks/search", take().requestUrl!!.encodedPath)
    }

    @Test fun providerAlbumDetailUsesOpaqueIdAndRealReturnedTrackCount() {
        val id = "alb_opaque_fixture"
        enqueue(remoteAlbum(id, source = null).put("songCount", 1).put("tracks", JSONArray().put(song())))
        val detail = api.album(id)
        assertEquals(id, detail.album.id); assertEquals(1, detail.album.knownTrackCount)
        assertNull(detail.album.source)
        assertEquals(listOf("trk_provider_1"), detail.songs.map { it.id })
        assertEquals("/api/albums/$id", take().requestUrl!!.encodedPath)
    }

    @Test fun providerArtistDetailVerifiesOpaqueIdInsteadOfTreatingItAsDisplayName() {
        val id = "art_opaque_fixture"
        enqueue(remoteArtist(id).put("songCount", 1).put("hasMore", false)
            .put("tracks", JSONArray().put(song())).put("albums", JSONArray().put(remoteAlbum())))
        val detail = api.artist(id)
        assertEquals(id, detail.artist.id); assertEquals("Provider artist", detail.artist.name)
        assertEquals(1, detail.artist.knownSongCount); assertNull(detail.artist.knownAlbumCount)
        assertEquals(listOf("alb_provider_1"), detail.albums.map { it.id })
        assertNull(detail.albums.single().knownTrackCount)
        assertEquals("/api/artists/$id", take().requestUrl!!.encodedPath)
        enqueue(remoteArtist("art_another").put("songCount", 1).put("hasMore", false)
            .put("tracks", JSONArray()).put("albums", JSONArray()))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.artist(id) }.failure)
        take()
    }

    @Test fun artistDetailReadsSafeCommonsAttributionWithoutOpeningProviderLinks() {
        val id = "art_attributed_fixture"
        val file = "https://commons.wikimedia.org/wiki/File:Artist_portrait.jpg"
        val license = "https://creativecommons.org/licenses/by-sa/4.0/"
        val credit = JSONObject().put("source", "commons").put("credit", "Portrait Author").put("license", "CC BY-SA 4.0")
            .put("pageUrl", "$file?uselang=zh").put("licenseUrl", license)
        fun detail(photo: JSONObject) = remoteArtist(id, source = "local").put("coverUrl", "/media/artist-photo/photo.webp")
            .put("songCount", 0).put("hasMore", false).put("tracks", JSONArray()).put("albums", JSONArray())
            .put("metadata", JSONObject().put("artistPhotos", JSONObject().put("photo", photo)))
        enqueue(detail(credit))
        val attribution = requireNotNull(api.artist(id).artist.photoAttribution)
        assertEquals("Portrait Author", attribution.credit)
        assertEquals("CC BY-SA 4.0", attribution.license)
        assertEquals(file, attribution.pageUrl)
        assertEquals(license, attribution.licenseUrl)
        assertEquals("/api/artists/$id", take().requestUrl!!.encodedPath)

        val bad = JSONObject(credit.toString()).put("pageUrl", "https://commons.wikimedia.org@photos.example/wiki/File:Artist.jpg")
        enqueue(detail(bad))
        assertNull(api.artist(id).artist.photoAttribution)
        take()
        assertEquals(3, server.requestCount)
    }

    @Test fun invalidCountTypesAndEmptyTitlesAreRejected() {
        enqueue(page("artists", JSONArray().put(localArtist().put("name", ""))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.artists("local") }.failure); take()
        enqueue(page("albums", JSONArray().put(localAlbum().put("title", ""))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.browseAlbums("local") }.failure); take()
        enqueue(page("albums", JSONArray().put(remoteAlbum().put("artist", JSONObject.NULL))))
        assertEquals("", api.browseAlbums("unknown").albums.single().artist); take()
        for (bad in listOf(-1, 1.5, "7")) {
            enqueue(page("artists", JSONArray().put(remoteArtist().put("songCount", bad))))
            assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.artists("bad") }.failure); take()
        }
    }

    @Test fun malformedOrControlIdsAreRejectedBeforeNetworkAndInResponses() {
        for (id in listOf("", ".", "..", " leading", "bad\nid", "x".repeat(3201))) {
            assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.album(id) }.failure)
        }
        for (id in listOf("", " ", "bad\nid", "x".repeat(301))) {
            assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.artist(id) }.failure)
        }
        assertEquals(1, server.requestCount)
        enqueue(page("albums", JSONArray().put(remoteAlbum(".."))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.browseAlbums("bad") }.failure); take()
    }

    @Test fun emptySearchBranchesRemainSuccessfulAndUnknownCountDefaultsAreCompatible() {
        enqueue(page("artists", JSONArray())); enqueue(page("albums", JSONArray()))
        assertTrue(api.artists("no match").artists.isEmpty()); take()
        assertTrue(api.browseAlbums("no match").albums.isEmpty()); take()
        assertEquals(3, com.arcinks.flaretune.model.Artist("Legacy", songCount = 3).knownSongCount)
        assertEquals(4, com.arcinks.flaretune.model.Album("id", "Title", "Artist", trackCount = 4).knownTrackCount)
    }
}
