package com.arcinks.flaretune

import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.FlareTuneApi
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.SESSION_COOKIE_NAME
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.data.readArtistPhotoAttribution
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.ArtistGroupMember
import com.arcinks.flaretune.model.ArtistPhotoCandidate
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.CatalogArtistCredit
import com.arcinks.flaretune.model.CatalogTrackPatch
import com.arcinks.flaretune.model.LibraryItem
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.LyricCandidate
import com.arcinks.flaretune.model.LyricCandidatePreview
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.artistPageLibraryRef
import com.arcinks.flaretune.ui.rankLyricCandidates
import com.arcinks.flaretune.ui.safeExternalHttpsUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Wave2CoreFixesTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var network: SessionNetwork

    @Before fun setUp() {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("::1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
    }

    @After fun tearDown() {
        network.retire()
        server.shutdown()
        base.dispatcher.executorService.shutdownNow()
        base.connectionPool.evictAll()
    }

    private fun api(mustChangePassword: Boolean = false): FlareTuneApi {
        val token = "a".repeat(43)
        server.enqueue(
            ok(
                JSONObject()
                    .put("authenticated", true)
                    .put("mustChangePassword", mustChangePassword)
                    .put("csrfToken", "csrf-1")
                    .put(
                        "user",
                        JSONObject()
                            .put("accountId", "acc-1")
                            .put("username", "listener")
                            .put("displayName", "Listener")
                            .put("role", "admin"),
                    ),
            ).setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=$token; Path=/; Secure; HttpOnly; Max-Age=3600"),
        )
        return FlareTuneApi(network).also {
            it.login("listener", "not-saved")
            server.takeRequest()
        }
    }

    private fun ok(data: JSONObject): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(JSONObject().put("ok", true).put("data", data).toString())

    @Test fun candidateRankingPlacesUncheckedAboveFailedAndUnqualified() {
        val scored = LyricCandidate("kugou", "1", "Song", "Artist")
        val unchecked = LyricCandidate("lrclib", "2", "Song", "Artist")
        val unqualified = LyricCandidate("youtube", "3", "Song", "Artist")
        val failed = LyricCandidate("custom", "4", "Song", "Artist")
        fun preview(score: Int?) = LyricCandidatePreview(
            lines = emptyList(), syncMode = "line", score = score,
            versionPoints = 0, syncPoints = 0, translationPoints = 0,
            versionEvidence = "none", translationAvailable = false, translationLanguage = null,
        )
        val ranked = rankLyricCandidates(
            listOf(failed, unqualified, unchecked, scored),
            mapOf(
                scored to Result.success(preview(20)),
                unqualified to Result.success(preview(null)),
                failed to Result.failure(ApiFailure(Failure.REQUEST, 503)),
            ),
        )
        assertEquals(listOf(scored, unchecked), ranked.take(2))
        assertEquals(setOf(unqualified, failed), ranked.drop(2).toSet())
    }

    @Test fun artistPhotoAttributionParsesKugouAndCommons() {
        val kugou = JSONObject()
            .put("source", "kugou")
            .put("credit", "KuGou Music")
            .put("license", "")
            .put("pageUrl", "https://www.kugou.com/singer/123.html")
            .readArtistPhotoAttribution()
        assertNotNull(kugou)
        assertEquals("KuGou Music", kugou!!.credit)
        assertEquals("https://www.kugou.com/singer/123.html", kugou.pageUrl)
        assertNull(kugou.licenseUrl)

        val commons = JSONObject()
            .put("source", "commons")
            .put("credit", "Author Name")
            .put("license", "CC BY 4.0")
            .put("licenseUrl", "https://creativecommons.org/licenses/by/4.0/")
            .put("pageUrl", "https://commons.wikimedia.org/wiki/File:Artist.jpg")
            .readArtistPhotoAttribution()
        assertNotNull(commons)
        assertEquals("CC BY 4.0", commons!!.license)

        val unsafeKugou = JSONObject()
            .put("source", "kugou")
            .put("credit", "KuGou Music")
            .put("license", "")
            .put("pageUrl", "javascript:alert(1)")
            .put("licenseUrl", "intent://evil#Intent;end")
            .readArtistPhotoAttribution()
        assertNotNull(unsafeKugou)
        assertEquals("", unsafeKugou!!.pageUrl)
        assertNull(unsafeKugou.licenseUrl)

        assertNull(safeExternalHttpsUrl("javascript:alert(1)"))
        assertNull(safeExternalHttpsUrl("data:text/html,<script>"))
        assertNull(safeExternalHttpsUrl("http://example.com/page"))
        assertNull(safeExternalHttpsUrl("https://user:pass@example.com/page"))
        assertEquals("https://commons.wikimedia.org/wiki/File:Artist.jpg", safeExternalHttpsUrl("https://commons.wikimedia.org/wiki/File:Artist.jpg"))
    }

    @Test fun sameSourceMultiMemberPinPrefersAlreadyPinnedMember() {
        val group = ArtistGroup(
            id = "art_grp_1",
            name = "Jay",
            sources = listOf("kugou"),
            members = listOf(
                ArtistGroupMember("art_kugou_1", "kugou", "1", "Jay 1"),
                ArtistGroupMember("art_kugou_2", "kugou", "2", "Jay 2"),
            ),
        )
        val artist = Artist("Jay", id = "art_grp_1", merged = true, sources = listOf("kugou"))
        val library = PersonalLibrary(
            revision = 3,
            items = listOf(
                LibraryItem(LibraryItemRef(LibraryItemKind.ARTIST, "art_kugou_2", "kugou"), "Jay 2", null, null, 100L),
            ),
        )
        val ref = artistPageLibraryRef(artist, group, "kugou", library)
        assertEquals("art_kugou_2", ref.id)
    }

    @Test fun lyricTimelineReadsWorkspaceAndRejectsMissingOrPlainTextAsUnsupported() {
        val client = api()
        server.enqueue(ok(JSONObject().put("status", "missing").put("etag", JSONObject.NULL).put("recordingVersion", "v1").put("revision", 0)))
        val missingError = assertThrows(ApiFailure::class.java) { client.lyricTimeline("trk_1") }
        assertEquals(422, missingError.httpStatus)
        assertEquals("LYRIC_TIMELINE_UNSUPPORTED", missingError.code)
        assertEquals("/api/tracks/trk_1/lyrics/workspace", server.takeRequest().path)

        server.enqueue(ok(JSONObject().put("status", "instrumental").put("etag", JSONObject.NULL).put("recordingVersion", "v1").put("revision", 0)))
        val instError = assertThrows(ApiFailure::class.java) { client.lyricTimeline("trk_1") }
        assertEquals(422, instError.httpStatus)
        assertEquals("LYRIC_TIMELINE_UNSUPPORTED", instError.code)
        server.takeRequest()

        server.enqueue(ok(
            JSONObject().put("status", "ready").put("etag", "tag-1").put("recordingVersion", "v1").put("revision", 1)
                .put("lyrics", JSONObject().put("syncMode", "line").put("lines", JSONArray().put(JSONObject().put("text", "Plain line").put("time", JSONObject.NULL)))),
        ))
        val plainError = assertThrows(ApiFailure::class.java) { client.lyricTimeline("trk_1") }
        assertEquals(422, plainError.httpStatus)
        assertEquals("LYRIC_TIMELINE_UNSUPPORTED", plainError.code)
    }

    @Test fun photoWriteApisValidateMutationSession() {
        val restricted = api(mustChangePassword = true)
        assertEquals(Failure.FORBIDDEN, assertThrows(ApiFailure::class.java) {
            restricted.artistPhotoCandidates("art_loc_1", "jay")
        }.failure)
        assertEquals(Failure.FORBIDDEN, assertThrows(ApiFailure::class.java) {
            restricted.automaticArtistPhoto("art_loc_1", 0L)
        }.failure)
        assertEquals(Failure.FORBIDDEN, assertThrows(ApiFailure::class.java) {
            restricted.selectArtistPhoto("art_loc_1", ArtistPhotoCandidate("cand", "https://upload.wikimedia.org/p.jpg", "commons"), 0L)
        }.failure)
        // Only the initial login request ran; none of the three photo write APIs hit the server.
        assertEquals(1, server.requestCount)
    }

    @Test fun updateCatalogTrackSendsArtistCreditsWithKeepIndexForAdmittedThirdPartyTrack() {
        val client = api()
        server.enqueue(ok(JSONObject().put("id", "trk_kugou_abc").put("title", "Song").put("mediaUrl", "/media/tracks/trk_kugou_abc")))
        client.updateCatalogTrack(
            "trk_kugou_abc",
            CatalogTrackPatch(
                artistCredits = listOf(CatalogArtistCredit(id = "art_loc_1"), CatalogArtistCredit(keepIndex = 1)),
                expectedUpdatedAt = "rev-1",
            ),
        )
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/admin/catalog/tracks/trk_kugou_abc", req.path)
        val body = JSONObject(req.body.readUtf8())
        val credits = body.getJSONArray("artistCredits")
        assertEquals(2, credits.length())
        assertEquals("art_loc_1", credits.getJSONObject(0).getString("id"))
        assertEquals(1, credits.getJSONObject(1).getInt("keepIndex"))
        assertTrue(!body.has("artistIds"))
    }
}
