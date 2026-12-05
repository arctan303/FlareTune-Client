package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import okhttp3.Call
import okhttp3.EventListener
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real TLS and the host's modern envelopes; no hostname-verifier bypass. */
class ClientApiContractsTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var network: SessionNetwork
    private val token = "C".repeat(43)

    @Before fun setup() {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("::1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
    }

    @After fun teardown() {
        network.retire()
        server.shutdown()
        base.dispatcher.executorService.shutdownNow()
        base.connectionPool.evictAll()
    }

    private fun response(body: JSONObject, status: Int = 200) = MockResponse().setResponseCode(status)
        .setHeader("Content-Type", "application/json").setBody(body.toString())
    private fun catalog(data: JSONObject) = JSONObject().put("ok", true).put("data", data)
    private fun member(data: JSONObject) = JSONObject().put("ok", true).put("data", data)
    private fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS)!!
    private fun api(): FlareTuneApi {
        server.enqueue(response(member(JSONObject().put("authenticated", true).put("mustChangePassword", false)
            .put("csrfToken", "client-api-csrf").put("user", JSONObject().put("accountId", "client-account")
                .put("username", "listener").put("displayName", "Listener"))))
            .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=$token; Path=/; Secure; HttpOnly; Max-Age=3600"))
        return FlareTuneApi(network).also { it.login("listener", "not-saved"); take() }
    }

    @Test fun wrongCurrentPasswordDoesNotInvalidateSessionButExpiredSessionDoes() {
        var invalidations = 0
        network.retire()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base,
            onInvalidated = { invalidations++ })
        val api = api()
        server.enqueue(response(JSONObject().put("ok", false).put("error", "CURRENT_PASSWORD_INCORRECT"), 401))
        val rejected = assertThrows(ApiFailure::class.java) { api.changePassword("wrong", "replacement") }
        assertEquals("CURRENT_PASSWORD_INCORRECT", rejected.code)
        assertEquals(0, invalidations)
        val request = take()
        assertEquals("/api/auth/change-password", request.path)
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("client-api-csrf", request.getHeader("X-CSRF-Token"))
        assertEquals("wrong", JSONObject(request.body.readUtf8()).getString("currentPassword"))
        server.enqueue(response(JSONObject().put("ok", false).put("error", "UNAUTHORIZED")
            .put("message", "CURRENT_PASSWORD_INCORRECT"), 401))
        assertEquals(Failure.SESSION_EXPIRED,
            assertThrows(ApiFailure::class.java) { api.changePassword("wrong", "replacement") }.failure)
        assertEquals(1, invalidations)
    }

    @Test fun siteAccessUsesMatchingNormalServerSessionAndReadsExistingAdminEndpoints() {
        val api = api()
        for ((role, account, restricted) in listOf(
            Triple("member", "client-account", false),
            Triple("admin", "another-account", false),
            Triple("admin", "client-account", true),
            Triple("admin", "client-account", false),
        )) {
            server.enqueue(response(member(JSONObject().put("authenticated", true).put("mustChangePassword", restricted)
                .put("user", JSONObject().put("accountId", account).put("role", role)))))
            assertEquals(role == "admin" && account == "client-account" && !restricted, api.canManageSiteSettings())
            val request = take()
            assertEquals("/api/auth/session", request.path)
            assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        }
        server.enqueue(response(JSONObject("""{"ok":true,"data":{"settings":{"instance.name":{"value":"Listening Room"}}}}""")))
        server.enqueue(response(JSONObject("""{"ok":true,"data":{"enabled":true,"connected":false,"needsReconnect":true}}""")))
        server.enqueue(response(JSONObject("""{"ok":true,"data":{"value":{"onlineEnabled":true,"completionEnabled":true,"automaticCompletionEnabled":false}}}""")))
        assertEquals(SiteSettingsStatus("Listening Room", true, false, true, true, false), api.readSiteSettings())
        for (path in listOf("/api/admin/settings", "/api/admin/extensions/youtube", "/api/admin/lyrics/settings")) {
            val request = take()
            assertEquals(path, request.path)
            assertEquals("GET", request.method)
            assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        }
    }

    @Test fun speakerListAndRefreshReuseAccountScopedWebEndpoints() {
        val api = api()
        val data = """{"ok":true,"data":{"connected":true,"needsReconnect":false,"devices":[{"id":"speaker-one","name":"Desk","hardware":"L05B","supported":true}]}}"""
        server.enqueue(response(JSONObject(data)))
        val status = api.readSpeakerSettings()
        assertEquals(SpeakerSettingsStatus(true, false, listOf(SpeakerSettingsDevice("speaker-one", "Desk", "L05B", true))), status)
        assertEquals("/api/speakers", take().path)
        server.enqueue(response(JSONObject(data)))
        assertEquals(status, api.refreshSpeakerDevices())
        val request = take()
        assertEquals("/api/speakers/devices", request.path)
        assertEquals("POST", request.method)
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("client-api-csrf", request.getHeader("X-CSRF-Token"))
    }

    @Test fun speakerCommandsUseWebReceiptsAndStartWithoutAnOffset() {
        val api = api()
        server.enqueue(response(JSONObject("""{"ok":true,"data":{"outcome":"sent","playback":{"audioId":"audio-one"}}}""")))
        assertEquals(SpeakerCommandReceipt(SpeakerCommandOutcome.SENT, "audio-one"),
            api.playOnSpeaker("desk", "track-one", 0.0))
        val play = take()
        assertEquals("/api/speakers/play", play.path)
        assertEquals("client-account", play.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("client-api-csrf", play.getHeader("X-CSRF-Token"))
        val body = JSONObject(play.body.readUtf8())
        assertEquals("desk", body.getString("speakerId"))
        assertEquals("track-one", body.getString("songId"))
        assertFalse(body.has("positionSeconds"))

        server.enqueue(response(JSONObject("""{"ok":true,"data":{"playback":{"matched":true,"audioId":"audio-one","status":"paused"}}}""")))
        assertEquals(SpeakerStatusReceipt(true, "audio-one", SpeakerTransportStatus.PAUSED), api.readSpeakerPlayback("desk"))
        assertEquals("/api/speakers/state", take().path)
    }
    @Test fun lyricConflictMessageCannotInvalidateTheAccountButExactAccountCodeDoes() {
        var invalidations = 0
        network.retire()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base,
            onInvalidated = { invalidations++ })
        val api = api()
        server.enqueue(response(JSONObject().put("ok", false).put("error", "LYRIC_RESULT_CHANGED")
            .put("message", "ACCOUNT_MISMATCH"), 409))
        try { api.lyrics("track-one"); fail("Expected lyric conflict") } catch (error: ApiFailure) {
            assertEquals("LYRIC_RESULT_CHANGED", error.code)
        }
        assertEquals(0, invalidations)
        assertTrue(network.isActive)
        server.enqueue(response(JSONObject().put("ok", false).put("error", "ACCOUNT_MISMATCH").put("message", "mismatch"), 409))
        try { api.lyrics("track-one"); fail("Expected account conflict") } catch (error: ApiFailure) {
            assertEquals(Failure.SESSION_EXPIRED, error.failure)
        }
        assertEquals(1, invalidations)
        assertFalse(network.isActive)
    }
    private fun song(id: String = "track-one", language: Any = "yue") = JSONObject().put("id", id)
        .put("title", "Night").put("artist", "Singer").put("album", "Album").put("duration", 12.25)
        .put("mediaUrl", "/media/tracks/$id").put("coverUrl", "/media/covers/$id.jpg").put("language", language)
    private fun songPage(rows: JSONArray = JSONArray().put(song()), nextCursor: String? = null) =
        catalog(JSONObject().put("tracks", rows).put("nextCursor", nextCursor ?: JSONObject.NULL))
    private fun summary(id: String = "playlist-real-id", kind: String = "regular") = JSONObject().put("id", id)
        .put("name", if (kind == "favorite") "我的收藏" else "Night songs").put("kind", kind).put("source", "member")
        .put("description", "Listen later").put("songCount", 2).put("revision", 7L)
        .put("previewCovers", JSONArray().put("/media/covers/a.jpg").put("https://cdn.example/b.jpg"))
        .put("customCoverUrl", "/api/account/images/cover").put("createdAt", 1000L).put("updatedAt", 2000L)
    private fun lyric(state: String = "ready", mode: String = "word") = JSONObject().put("version", 2)
        .put("source", "manual").put("format", "lrc").put("syncMode", mode).put("sourceId", "lyrics-workbench")
        .put("resultRef", "signed.fixture-ref").put("offsetMs", 250).put("quality", "good")
        .put("lines", JSONArray().put(JSONObject().put("text", "Hello world").put("time", 1.25).put("endTime", 3.25)
            .put("tlyric", "旧行内译文").put("words", JSONArray()
                .put(JSONObject().put("text", "Hello ").put("startTime", 1.25).put("endTime", 2.25))
                .put(JSONObject().put("text", "world").put("startTime", 2.25).put("endTime", 3.25)))))
        .put("translation", JSONObject().put("supported", true).put("state", state).also {
            if (state == "ready") it.put("lines", JSONArray().put("你好，世界"))
        }).put("translationAvailable", state == "ready").put("translationState", state)

    @Test fun languageFiltersUseLegalCollectionsAndOmitAllOnSearchAndAlbums() {
        val api = api()
        server.enqueue(response(songPage()))
        assertEquals("yue", api.songs("", 0, "all").songs.single().language)
        var request = take()
        assertEquals("/api/tracks", request.requestUrl!!.encodedPath)
        assertNull(request.requestUrl!!.queryParameter("language"))
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("$SESSION_COOKIE_NAME=$token", request.getHeader("Cookie"))
        server.enqueue(response(songPage(nextCursor = "catalog-next")))
        val first = api.songs("", 0, "zh")
        assertEquals("zh", take().requestUrl!!.queryParameter("language"))
        server.enqueue(response(songPage(JSONArray().put(song(language = "ZH-Hant")))))
        assertEquals("ZH-Hant", api.songs("", first.nextOffset, "zh", "desc", first.nextCursor, null).songs.single().language)
        request = take()
        assertEquals("zh", request.requestUrl!!.queryParameter("language"))
        assertEquals("catalog-next", request.requestUrl!!.queryParameter("cursor"))
        assertNull(request.requestUrl!!.queryParameter("page"))
        server.enqueue(response(songPage(JSONArray().put(song(language = JSONObject.NULL)))))
        assertNull(api.songs("a & 中", 0, "all").songs.single().language)
        request = take()
        assertEquals("/api/tracks/search", request.requestUrl!!.encodedPath)
        assertNull(request.requestUrl!!.queryParameter("language"))
        assertEquals("a & 中", request.requestUrl!!.queryParameter("q"))
        server.enqueue(response(songPage()))
        api.songs("night", 50, "ja")
        assertEquals("ja", take().requestUrl!!.queryParameter("language"))
        repeat(2) { server.enqueue(response(catalog(JSONObject().put("albums", JSONArray()).put("hasMore", false)))) }
        api.albums(0, "all"); assertNull(take().requestUrl!!.queryParameter("language"))
        api.albums(20, "en"); assertEquals("en", take().requestUrl!!.queryParameter("language"))
        val before = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.songs("", 0, "ZH") }.failure)
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.albums(0, "unknown") }.failure)
        assertEquals(before, server.requestCount)
    }

    @Test fun searchPaginationUsesTheOpaqueCursorAndRejectsAnInvalidCursor() {
        val api = api()
        server.enqueue(response(songPage(nextCursor = "opaque.search+/?&")))
        val first = api.songs("night", 0, "en")
        assertTrue(first.hasMore)
        assertEquals("opaque.search+/?&", first.nextCursor)
        assertNull(take().requestUrl!!.queryParameter("cursor"))

        server.enqueue(response(songPage(JSONArray())))
        val last = api.songs("night", first.nextOffset, "en", "desc", first.nextCursor, null)
        assertFalse(last.hasMore)
        assertEquals(first.nextCursor, take().requestUrl!!.queryParameter("cursor"))

        server.enqueue(response(catalog(JSONObject().put("tracks", JSONArray()).put("nextCursor", 50))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.songs("night", 0) }.failure)
    }

    @Test fun searchPartialContinuationUsesServerCursorWithoutChangingTheRequestedBatchSize() {
        val api = api()
        val externalId = "trk_yt_12345678901"
        fun searchPage(reason: String, tracks: JSONArray, nextCursor: String) = catalog(JSONObject()
            .put("tracks", tracks).put("nextCursor", nextCursor)
            .put("sourceWarnings", JSONArray().put(JSONObject().put("source", "youtube")
                .put("code", reason).put("reason", reason))))

        server.enqueue(response(searchPage("CONTINUATION_PARTIAL",
            JSONArray().put(song(externalId).put("source", "youtube")), "partial-next")))
        val partial = api.songs("AI SCREAM!", 0)
        assertEquals(listOf(externalId), partial.songs.map { it.id })
        assertTrue(partial.partialSources)
        assertTrue(partial.hasMore)
        assertTrue(partial.retryContinuation)
        assertEquals("partial-next", partial.nextCursor)
        assertEquals("50", take().requestUrl!!.queryParameter("limit"))

        server.enqueue(response(searchPage("SOURCE_UNAVAILABLE", JSONArray().put(song()), "local-next")))
        val fallback = api.songs("AI SCREAM!", partial.nextOffset, "all", "desc", partial.nextCursor, null)
        assertTrue(fallback.partialSources)
        assertTrue(fallback.hasMore)
        assertFalse(fallback.retryContinuation)
        assertEquals("local-next", fallback.nextCursor)
        val continuation = take().requestUrl!!
        assertEquals("partial-next", continuation.queryParameter("cursor"))
        assertEquals("50", continuation.queryParameter("limit"))
        assertNull(continuation.queryParameter("offset"))
    }

    @Test fun modernPlaylistsRetainRealFavoriteIdsArtworkRevisionAndAddedAtOrder() {
        val api = api()
        server.enqueue(response(member(JSONObject().put("playlists", JSONArray().put(summary("fav_unique", "favorite")).put(summary())))))
        val summaries = api.playlists()
        assertEquals("fav_unique", summaries.first().id)
        assertEquals(7L, summaries.last().revision)
        assertEquals(server.url("/api/account/images/cover").toString(), summaries.last().customCoverUrl)
        assertEquals(server.url("/media/covers/a.jpg").toString(), summaries.last().previewCovers.first())
        assertEquals("/api/account/playlists", take().path)
        val tracks = JSONArray().put(song("second").put("sortOrder", 1).put("addedAt", 5000L))
            .put(song("first").put("sortOrder", 0).put("addedAt", 4000L))
        server.enqueue(response(member(JSONObject().put("playlist", summary().put("tracks", tracks)))))
        val detail = api.playlist("playlist-real-id")
        assertEquals(listOf("first", "second"), detail.songs.map { it.id })
        assertEquals(listOf(4000L, 5000L), detail.entries.map { it.addedAt })
        assertEquals(listOf(0, 1), detail.entries.map { it.sortOrder })
        assertEquals(2, detail.playlist.songCount)
        assertEquals(1000L, detail.playlist.createdAt)
        assertEquals(2000L, detail.playlist.updatedAt)
        val request = take()
        assertEquals("/api/account/playlists/playlist-real-id", request.path)
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
    }

    @Test fun songAndPlaylistIdsStayWithinOneEncodedPathSegmentAndMustMatchResponse() {
        val api = api()
        val id = "track/part?name#中"
        server.enqueue(response(catalog(song(id))))
        assertEquals(id, api.song(id).id)
        val request = take()
        assertEquals(id, request.requestUrl!!.pathSegments.last())
        assertTrue(request.requestUrl!!.encodedPath.startsWith("/api/tracks/track%2F"))
        assertNull(request.requestUrl!!.query)
        server.enqueue(response(member(JSONObject().put("playlist", summary("other").put("tracks", JSONArray())))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.playlist("expected") }.failure)
        take()
        val count = server.requestCount
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.song("..") }.failure)
        assertEquals(count, server.requestCount)
    }

    @Test fun unifiedLyricsKeepSecondsWordTimingPairedTranslationAndGetResultRef() {
        val api = api()
        server.enqueue(response(catalog(lyric())))
        val doc = api.lyrics("track-one", "opaque.ref+/?&")
        assertEquals("lyrics-workbench", doc.sourceId)
        assertEquals(LyricTranslationStatus.READY, doc.translationState)
        assertTrue(doc.translationSupported)
        assertEquals("word", doc.syncMode)
        assertEquals("你好，世界", doc.lines.single().translation)
        assertEquals(1.25, doc.lines.single().timeSeconds!!, 0.00001)
        assertEquals(3.25, doc.lines.single().endTimeSeconds!!, 0.00001)
        assertEquals(2.25, doc.lines.single().words.last().startTimeSeconds, 0.00001)
        assertTrue(doc.interludes.isEmpty())
        val request = take()
        assertEquals("/api/tracks/track-one/lyrics", request.requestUrl!!.encodedPath)
        assertEquals("opaque.ref+/?&", request.requestUrl!!.queryParameter("resultRef"))
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("$SESSION_COOKIE_NAME=$token", request.getHeader("Cookie"))
    }

    @Test fun optionalLyricInterludesUseSecondsAndDoNotAlterPairedTranslation() {
        val api = api()
        val data = lyric().put("etag", "fixture-etag").put("interludes", JSONArray()
            .put(JSONObject().put("time", 6.59).put("endTime", 11.52))
            .put(JSONObject().put("time", 20).put("endTime", 19))
            .put(JSONObject().put("time", "12").put("endTime", 13)))
        server.enqueue(response(catalog(data)))
        val doc = api.lyrics("track-one")
        assertEquals(listOf(LyricInterlude(6.59, 11.52)), doc.interludes)
        assertEquals("你好，世界", doc.lines.single().translation)
        take()

        server.enqueue(response(catalog(data)))
        val timeline = api.lyricTimeline("track-one")
        assertEquals(doc.interludes, timeline.document.interludes)
        take()

        server.enqueue(response(catalog(data.put("interludes", JSONArray()
            .put(JSONObject().put("time", 0).put("endTime", 0.7))))))
        val adjusted = api.saveLyricTimeline("track-one", -500, timeline.etag)
        assertEquals(listOf(LyricInterlude(0.0, 0.7)), adjusted.document.interludes)
        val request = take()
        assertEquals("PUT", request.method)
        val payload = JSONObject(request.body.readUtf8())
        assertEquals(setOf("deltaMs", "etag"), payload.keys().asSequence().toSet())
        assertEquals(-500, payload.getInt("deltaMs"))
    }

    @Test fun workspaceReadsTheSavedLyricsAndRescrapePostsTheExactVersionAsAMember() {
        val api = api()
        val path = "/api/tracks/track-one/lyrics"
        val workspaceData = JSONObject().put("recordingVersion", "recording-one").put("revision", 7)
            .put("status", "ready").put("etag", "old-file").put("lyrics", lyric().put("status", "ready"))
        server.enqueue(response(member(workspaceData)))
        val saved = api.lyricWorkspace("track-one")
        assertEquals("你好，世界", saved.document.lines.single().translation)
        val read = take()
        assertEquals("GET", read.method)
        assertEquals("$path/workspace", read.path)

        val missing = workspaceData.put("status", "missing").put("revision", 8)
            .put("etag", JSONObject.NULL).put("lyrics", JSONObject.NULL)
        server.enqueue(response(member(missing)))
        val empty = api.lyricWorkspace("track-one")
        assertTrue(empty.document.lines.isEmpty())
        assertNull(empty.etag)
        assertEquals("$path/workspace", take().path)

        val replacement = lyric("pending").put("status", "ready").put("recordingVersion", "recording-one")
            .put("revision", 9).put("resultRef", "new-reference")
        server.enqueue(response(member(replacement)))
        val document = api.rescrapeLyrics("track-one", empty)
        assertEquals("new-reference", document.resultRef)
        assertEquals(LyricTranslationStatus.PENDING, document.translationState)
        val write = take()
        assertEquals("POST", write.method)
        assertEquals("$path/rescrape", write.path)
        assertEquals(network.address.origin, write.getHeader("Origin"))
        assertEquals("FlareTune", write.getHeader("X-Requested-With"))
        assertEquals("client-api-csrf", write.getHeader("X-CSRF-Token"))
        assertEquals("client-account", write.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("$SESSION_COOKIE_NAME=$token", write.getHeader("Cookie"))
        val body = JSONObject(write.body.readUtf8())
        assertEquals(setOf("expectedRevision", "recordingVersion", "etag"), body.keys().asSequence().toSet())
        assertEquals(8L, body.getLong("expectedRevision"))
        assertEquals("recording-one", body.getString("recordingVersion"))
        assertTrue(body.isNull("etag"))

        server.enqueue(response(JSONObject().put("ok", false).put("error", "LYRIC_RESULT_CHANGED"), 409))
        val conflict = assertThrows(ApiFailure::class.java) { api.rescrapeLyrics("track-one", saved) }
        assertEquals(409, conflict.httpStatus)
        assertEquals("LYRIC_RESULT_CHANGED", conflict.code)
        assertEquals("old-file", JSONObject(take().body.readUtf8()).getString("etag"))
        assertTrue(network.isActive)
    }

    @Test fun registeredYouTubeLyricsKeepTheEmptyRecordingVersionOnTheWire() {
        val api = api()
        val track = "trk_youtube_example"
        server.enqueue(response(member(JSONObject().put("recordingVersion", "").put("revision", 0)
            .put("status", "missing").put("etag", JSONObject.NULL).put("lyrics", JSONObject.NULL))))
        val workspace = api.lyricWorkspace(track)
        assertEquals("", workspace.recordingVersion)
        assertEquals("/api/tracks/$track/lyrics/workspace", take().path)
        server.enqueue(response(member(lyric().put("status", "ready").put("recordingVersion", "").put("revision", 1))))
        assertEquals("Hello world", api.rescrapeLyrics(track, workspace).lines.single().text)
        assertEquals("", JSONObject(take().body.readUtf8()).getString("recordingVersion"))
    }

    @Test fun editedLyricSearchInspectsTheScoreAndPublishesOnlyTheSelectedCandidateToThePlayingTrack() {
        val api = api()
        val track = "trk_youtube_example"
        val path = "/api/tracks/$track/lyrics/candidates"
        val query = LyricSearchQuery("踊り子 & encore", "ヴァウンディ + Vaundy")
        val source = "lyric_${"a".repeat(32)}"
        val id = "edited:lyric-1"
        val identity = JSONObject().put("source", source).put("providerLyricId", id)
        val candidateSummary = JSONObject(identity.toString()).put("matchedTitle", "踊り子")
            .put("matchedArtist", "Vaundy").put("matchedAlbum", "replica").put("score", 100)
        server.enqueue(response(member(JSONObject().put("candidates", JSONArray().put(candidateSummary))
            .put("warnings", JSONArray().put(JSONObject().put("source", "lrclib").put("code", "timeout")))
            .put("truncated", false))))
        server.enqueue(response(member(JSONObject().put("details", JSONArray().put(JSONObject()
            .put("id", source).put("name", "酷狗音乐"))))))

        val search = api.searchLyricCandidates(track, query)
        val candidate = search.candidates.single()
        assertEquals(LyricCandidate(source, id, "踊り子", "Vaundy", "replica"), candidate)
        assertEquals(mapOf(source to "酷狗音乐"), search.sourceNames)
        assertTrue(search.partial)
        val find = take()
        assertEquals("GET", find.method)
        assertEquals(path, find.requestUrl!!.encodedPath)
        assertEquals(query.title, find.requestUrl!!.queryParameter("title"))
        assertEquals(query.artist, find.requestUrl!!.queryParameter("artist"))
        assertEquals("/api/lyrics/sources", take().path)

        val lines = lyric().getJSONArray("lines")
        val previewLyrics = JSONObject().put("version", 2).put("lines", lines)
            .put("source", source).put("format", "krc").put("syncMode", "word")
            .put("interludes", JSONArray().put(JSONObject().put("time", 3.5).put("endTime", 9.1)))
        val ranking = JSONObject().put("score", 24).put("version", 11).put("sync", 12)
            .put("translation", 1).put("versionEvidence", "aligned").put("durationDelta", 0.9)
        val result = JSONObject(identity.toString()).put("state", "ready").put("syncMode", "word")
            .put("lyrics", previewLyrics).put("ranking", ranking).put("rankingUsesSearch", true)
            .put("translationAvailable", true).put("translation", JSONObject().put("language", "ja")
                .put("lines", JSONArray().put("こんにちは")))
        fun enqueueInspection(item: JSONObject) {
            server.enqueue(response(member(JSONObject().put("results", JSONArray().put(item)))))
        }
        val otherCandidate = candidate.copy(source = "lrclib")
        val missing = JSONObject(identity.toString()).put("source", otherCandidate.source).put("state", "error")
            .put("error", JSONObject().put("code", "candidate_not_found"))
        server.enqueue(response(member(JSONObject().put("results", JSONArray().put(missing).put(result)))))
        val batch = api.inspectLyricCandidates(track, query, listOf(candidate, otherCandidate))
        val preview = batch.getValue(candidate).getOrThrow()
        assertEquals("LYRIC_CANDIDATE_NOT_FOUND", (batch.getValue(otherCandidate).exceptionOrNull() as ApiFailure).code)
        assertEquals("word", preview.syncMode)
        assertEquals(24, preview.score)
        assertEquals(0.9, preview.durationDeltaSeconds)
        assertEquals(listOf(LyricInterlude(3.5, 9.1)), preview.interludes)
        assertEquals("aligned", preview.versionEvidence)
        assertEquals(listOf(11, 12, 1), listOf(preview.versionPoints, preview.syncPoints, preview.translationPoints))
        assertTrue(preview.rankingUsesSearch)
        assertTrue(preview.translationAvailable)
        assertEquals("ja", preview.translationLanguage)
        assertEquals("こんにちは", preview.lines.single().translation)
        assertEquals(LyricWord("world", 2.25, 3.25), preview.lines.single().words.last())
        val inspect = take()
        assertEquals("$path/inspect", inspect.path)
        assertEquals("client-api-csrf", inspect.getHeader("X-CSRF-Token"))
        val inspectBody = JSONObject(inspect.body.readUtf8())
        assertEquals(query.title, inspectBody.getString("searchTitle"))
        assertEquals(query.artist, inspectBody.getString("searchArtist"))
        val inspectedCandidates = inspectBody.getJSONArray("candidates")
        assertEquals(2, inspectedCandidates.length())
        assertEquals(otherCandidate.source, inspectedCandidates.getJSONObject(1).getString("source"))
        assertEquals(id, inspectedCandidates.getJSONObject(1).getString("providerLyricId"))
        val inspectedIdentity = inspectedCandidates.getJSONObject(0)
        assertEquals(mapOf("source" to source, "providerLyricId" to id),
            inspectedIdentity.keys().asSequence().associateWith(inspectedIdentity::getString))

        ranking.put("score", JSONObject.NULL).put("version", 0).put("sync", 0).put("translation", 0).put("versionEvidence", "drift")
        enqueueInspection(result)
        val mismatched = api.inspectLyricCandidate(track, query, candidate)
        assertNull(mismatched.score)
        assertEquals("drift", mismatched.versionEvidence)
        assertEquals(preview.lines, mismatched.lines)
        take()

        val workspace = LyricWorkspace("", 0, null, LyricDocument())
        server.enqueue(response(member(lyric("pending").put("status", "ready")
            .put("recordingVersion", "").put("revision", 1))))
        assertEquals(LyricTranslationStatus.PENDING, api.applyLyricCandidate(track, workspace, query, candidate).translationState)
        val apply = take()
        assertEquals("POST", apply.method)
        assertEquals("$path/apply", apply.path)
        assertEquals(network.address.origin, apply.getHeader("Origin"))
        assertEquals("client-api-csrf", apply.getHeader("X-CSRF-Token"))
        val write = JSONObject(apply.body.readUtf8())
        assertEquals(setOf("expectedRevision", "recordingVersion", "etag", "source", "providerLyricId", "searchTitle", "searchArtist"),
            write.keys().asSequence().toSet())
        assertEquals(0L, write.getLong("expectedRevision"))
        assertEquals("", write.getString("recordingVersion"))
        assertTrue(write.isNull("etag"))
        assertEquals(source, write.getString("source"))
        assertEquals(id, write.getString("providerLyricId"))
        assertEquals(query.title, write.getString("searchTitle"))
        assertEquals(query.artist, write.getString("searchArtist"))

        server.enqueue(response(JSONObject().put("ok", false).put("error", "LYRIC_RESULT_CHANGED"), 409))
        val conflict = assertThrows(ApiFailure::class.java) { api.applyLyricCandidate(track, workspace, query, candidate) }
        assertEquals(409, conflict.httpStatus)
        assertEquals("LYRIC_RESULT_CHANGED", conflict.code)
        assertEquals("$path/apply", take().path)
        assertTrue(network.isActive)

        enqueueInspection(JSONObject(identity.toString()).put("state", "error")
            .put("error", JSONObject().put("code", "candidate_not_found")))
        val unavailable = assertThrows(ApiFailure::class.java) { api.inspectLyricCandidate(track, query, candidate) }
        assertEquals(404, unavailable.httpStatus)
        assertEquals("LYRIC_CANDIDATE_NOT_FOUND", unavailable.code)
        assertEquals("$path/inspect", take().path)
    }

    @Test fun translationPostUsesOnlyCurrentRefAndKeepsPendingStateAndCsrf() {
        val api = api()
        server.enqueue(response(catalog(lyric("pending"))))
        val doc = api.translateLyrics("track-one", "current.result-ref")
        assertEquals(LyricTranslationStatus.PENDING, doc.translationState)
        assertEquals("旧行内译文", doc.lines.single().translation)
        val request = take()
        assertEquals("POST", request.method)
        assertEquals("/api/tracks/track-one/lyrics/translate", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("resultRef"), body.keys().asSequence().toSet())
        assertEquals("current.result-ref", body.getString("resultRef"))
        assertEquals("client-api-csrf", request.getHeader("X-CSRF-Token"))
        assertEquals("FlareTune", request.getHeader("X-Requested-With"))
        assertEquals(network.address.origin, request.getHeader("Origin"))
        assertEquals("$SESSION_COOKIE_NAME=$token", request.getHeader("Cookie"))
    }

    @Test fun translationHeartbeatPreservesTerminalStatusAndParsesWhitespaceBeforeSuccess() {
        val api = api()
        fun started(payload: JSONObject) = MockResponse().setResponseCode(200)
            .setHeader("Content-Type", "application/json").setBody(" \n\n\n$payload")
            .throttleBody(4, 1, TimeUnit.MILLISECONDS)
        fun failed(status: Int, code: String) = JSONObject().put("ok", false).put("code", status).put("error", code)
        val changed = failed(409, "LYRIC_RESULT_CHANGED")

        server.enqueue(started(changed))
        val conflict = assertThrows(ApiFailure::class.java) { api.translateLyrics("track-one", "current.result-ref") }
        assertEquals(Failure.REQUEST, conflict.failure)
        assertEquals(409, conflict.httpStatus)
        assertEquals("LYRIC_RESULT_CHANGED", conflict.code)
        assertTrue(network.isActive)
        assertEquals("/api/tracks/track-one/lyrics/translate", take().path)

        server.enqueue(started(failed(503, "LYRIC_PROCESSING_FAILED")))
        val unavailable = assertThrows(ApiFailure::class.java) { api.translateLyrics("track-one", "current.result-ref") }
        assertEquals(503, unavailable.httpStatus)
        assertEquals("LYRIC_PROCESSING_FAILED", unavailable.code)
        take()

        server.enqueue(started(changed))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.lyrics("track-one") }.failure)
        take()

        server.enqueue(started(catalog(lyric())))
        val document = api.translateLyrics("track-one", "current.result-ref")
        assertEquals(LyricTranslationStatus.READY, document.translationState)
        assertEquals("你好，世界", document.lines.single().translation)
        take()
    }

    @Test fun optionalTranslationLanguagesArePreservedWithoutGuessingMissingOrUnknownTags() {
        val api = api()
        val examples = listOf("zh-CN" to "zh", "en" to "zh-Hant", "x-future" to "future-target", "" to "", null to null)
        for ((language, target) in examples) {
            val payload = lyric("idle")
            payload.getJSONObject("translation").apply {
                put("language", language ?: JSONObject.NULL)
                put("targetLanguage", target ?: JSONObject.NULL)
            }
            server.enqueue(response(catalog(payload)))
            val doc = api.lyrics("track-one")
            assertEquals(language, doc.translationLanguage)
            assertEquals(target, doc.translationTargetLanguage)
            take()
        }
        server.enqueue(response(catalog(lyric())))
        val legacy = api.lyrics("track-one")
        assertNull(legacy.translationLanguage)
        assertNull(legacy.translationTargetLanguage)
        assertEquals("你好，世界", legacy.lines.single().translation)
        take()
        val pending = lyric("pending").apply { getJSONObject("translation").put("targetLanguage", "en") }
        server.enqueue(response(catalog(pending)))
        assertEquals("en", api.translateLyrics("track-one", "current.result-ref").translationTargetLanguage)
        take()
    }

    @Test fun invalidWordTimelineSafelyFallsBackWithoutInventingTimeAndPlainLyricsRemainUntimed() {
        val api = api()
        val malformed = lyric("idle")
        malformed.getJSONArray("lines").getJSONObject(0).getJSONArray("words").getJSONObject(1).put("startTime", 1.5)
        server.enqueue(response(catalog(malformed)))
        val downgraded = api.lyrics("track-one")
        assertEquals("line", downgraded.syncMode)
        assertTrue(downgraded.lines.single().words.isEmpty())
        assertEquals(1.25, downgraded.lines.single().timeSeconds!!, 0.00001); take()
        val plain = lyric("unavailable", "none").put("format", "plain")
            .put("lines", JSONArray().put(JSONObject().put("text", "Untimed text").put("tlyric", "静态译文")))
        plain.getJSONObject("translation").put("supported", false)
        server.enqueue(response(catalog(plain)))
        val doc = api.lyrics("track-one")
        assertNull(doc.lines.single().timeSeconds)
        assertTrue(doc.lines.single().words.isEmpty())
        assertEquals("静态译文", doc.lines.single().translation)
        assertEquals("none", doc.syncMode)
    }

    @Test fun instrumentalUnionNeedsNoOrdinaryResultFieldsAndEmptyNormalSuccessIsRejected() {
        val api = api()
        server.enqueue(response(catalog(JSONObject().put("version", 2).put("status", "not_needed").put("reason", "instrumental")
            .put("source", JSONObject.NULL).put("format", JSONObject.NULL).put("syncMode", "none").put("lines", JSONArray())
            .put("translation", JSONObject().put("supported", false).put("state", "not_needed")))))
        val instrumental = api.lyrics("track-one")
        assertTrue(instrumental.instrumental)
        assertEquals(LyricTranslationStatus.NOT_NEEDED, instrumental.translationState)
        assertNull(instrumental.resultRef); assertTrue(instrumental.lines.isEmpty()); take()
        for (bad in listOf(lyric().put("lines", JSONArray()), lyric().put("version", 1),
            lyric().put("translation", JSONObject().put("supported", true).put("state", "ready").put("lines", JSONArray())))) {
            server.enqueue(response(catalog(bad)))
            assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.lyrics("track-one") }.failure)
            take()
        }
    }

    @Test fun lyric404AndResult409KeepMachineReasonsWithoutRetiringTheAccount() {
        val api = api()
        for (reason in listOf("lyrics_not_found", "song_not_found")) {
            server.enqueue(response(JSONObject().put("ok", false).put("error", "NOT_FOUND").put("reason", reason).put("message", "not found"), 404))
            val error = assertThrows(ApiFailure::class.java) { api.lyrics("track-one") }
            assertEquals(404, error.httpStatus); assertEquals(reason, error.reason)
            assertEquals(Failure.REQUEST, error.failure); assertTrue(network.isActive); take()
        }
        server.enqueue(response(JSONObject().put("ok", false).put("error", "LYRIC_RESULT_RETIRED").put("message", "Reload"), 409))
        val stale = assertThrows(ApiFailure::class.java) { api.lyrics("track-one", "old.ref") }
        assertEquals(409, stale.httpStatus); assertEquals("LYRIC_RESULT_RETIRED", stale.code)
        assertEquals(Failure.REQUEST, stale.failure); assertTrue(network.isActive); take()
        server.enqueue(response(JSONObject().put("ok", false).put("error", "<unsafe upstream message>").put("reason", "bad reason"), 502))
        val unsafe = assertThrows(ApiFailure::class.java) { api.lyrics("track-one") }
        assertNull(unsafe.code); assertNull(unsafe.reason); assertEquals(502, unsafe.httpStatus)
    }

    @Test fun exactAccountChangedRetiresCookiesWhileLyricConflictDoesNot() {
        val api = api()
        server.enqueue(response(JSONObject().put("ok", false).put("error", "ACCOUNT_MISMATCH").put("message", "mismatch"), 409))
        val changed = assertThrows(ApiFailure::class.java) { api.playlists() }
        assertEquals(Failure.SESSION_EXPIRED, changed.failure)
        assertEquals("ACCOUNT_MISMATCH", changed.code)
        assertFalse(network.isActive)
        assertNull(network.jar.serialized())
    }

    @Test fun fiveHundredUnicodeIdsResolveInBoundedAuthenticatedBatchesWithStableMissingOrder() {
        val api = api()
        val ids = (0 until 500).map { "界".repeat(76) + it.toString().padStart(4, '0') }
        val missing = setOf(ids[10], ids[401])
        val received = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.bodySize > 64 * 1024) return response(JSONObject().put("ok", false).put("error", "invalid_input"), 400)
                val values = JSONObject(request.body.clone().readUtf8()).getJSONArray("trackIds")
                val batch = (0 until values.length()).map(values::getString)
                received += batch
                val rows = JSONArray()
                batch.asReversed().filterNot { it in missing }.forEach { rows.put(song(it)) }
                return response(catalog(JSONObject().put("tracks", rows).put("missingIds",
                    JSONArray(batch.filter { it in missing }))))
            }
        }
        assertEquals(ids.filterNot { it in missing }, api.resolveSongs(ids).map { it.id })
        assertEquals(ids, received.flatten())
        assertEquals(3, received.size)
        repeat(received.size) {
            val request = take()
            assertEquals("POST", request.method)
            assertEquals("/api/tracks/resolve", request.path)
            assertTrue(request.bodySize <= 60 * 1024)
            assertTrue(JSONObject(request.body.readUtf8()).getJSONArray("trackIds").length() <= 200)
            assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
            assertEquals("client-api-csrf", request.getHeader("X-CSRF-Token"))
            assertEquals("FlareTune", request.getHeader("X-Requested-With"))
            assertEquals(network.address.origin, request.getHeader("Origin"))
            assertEquals("$SESSION_COOKIE_NAME=$token", request.getHeader("Cookie"))
        }
    }

    @Test fun resolveSongsSkipsEmptyInputAndMissingIdsAndUsesOneAuthenticatedBatch() {
        val api = api()
        val before = server.requestCount
        assertTrue(api.resolveSongs(emptyList()).isEmpty())
        assertEquals(before, server.requestCount)
        server.enqueue(response(catalog(JSONObject().put("tracks", JSONArray().put(song("second")).put(song("first")).put(song("unrequested")))
            .put("missingIds", JSONArray().put("gone")))))
        assertEquals(listOf("first", "second"), api.resolveSongs(listOf("first", "gone", "second", "first")).map { it.id })
        val request = take()
        assertEquals("POST", request.method)
        assertEquals("/api/tracks/resolve", request.path)
        assertEquals(listOf("first", "gone", "second"), JSONObject(request.body.readUtf8()).getJSONArray("trackIds").let { a -> (0 until a.length()).map(a::getString) })
        assertEquals("client-api-csrf", request.getHeader("X-CSRF-Token"))
        assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
        assertEquals(Failure.REQUEST, assertThrows(ApiFailure::class.java) { api.resolveSongs(List(501) { "id-$it" }) }.failure)
    }

    @Test fun mixedResolveRetriesOmittedColdTracksOnceAndKeepsServerAvailabilityAndOrder() {
        val api = api()
        val remote = (0..17).map { "trk_item_$it" }
        val local = "trk_item_local"
        val requested = remote.take(4) + local + remote.drop(4)
        val temporarilyMissing = remote[1]
        val disabled = remote[2]
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val ids = JSONObject(request.body.clone().readUtf8()).getJSONArray("trackIds")
                val batch = (0 until ids.length()).map(ids::getString)
                val handledRemote = batch.filter { it in remote }.take(6)
                val tracks = JSONArray()
                batch.asReversed().filter { it == local || it in handledRemote && it != temporarilyMissing }.forEach { id ->
                    tracks.put(song(id).put("source", if (id == local) "local" else "youtube").apply {
                        if (id == disabled) put("availability", JSONObject().put("status", "source_disabled"))
                    })
                }
                return response(catalog(JSONObject().put("tracks", tracks).put("sourceWarnings", JSONArray().put(
                    JSONObject().put("source", "youtube").put("code", "unavailable").put("reason", "YOUTUBE_RESOLVE_PARTIAL"),
                ))))
            }
        }

        val resolved = api.resolveSongs(requested)
        assertEquals(requested.filterNot { it == temporarilyMissing }, resolved.map { it.id })
        assertEquals(AvailabilityStatus.SOURCE_DISABLED, resolved.first { it.id == disabled }.availability.status)
        assertFalse(resolved.first { it.id == disabled }.canPlay)
        assertTrue(resolved.first { it.id == remote[6] }.canPlay)
        assertEquals(5, server.requestCount) // Login, initial resolution, three bounded follow-ups.
        val batches = List(4) {
            val request = take()
            assertEquals("/api/tracks/resolve", request.path)
            assertEquals("client-account", request.getHeader("X-FlareTune-Expected-Account"))
            val ids = JSONObject(request.body.readUtf8()).getJSONArray("trackIds")
            (0 until ids.length()).map(ids::getString)
        }
        assertEquals(requested, batches[0])
        assertEquals((listOf(temporarilyMissing) + remote.drop(6)).chunked(6), batches.drop(1))
    }

    @Test fun mixedResolveRetainsAvailableTracksOnRetryOutageButPropagatesAccountMismatch() {
        val cancelledResolve = CountDownLatch(1)
        val observedBase = base.newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                if (call.request().url.encodedPath == "/api/tracks/resolve") cancelledResolve.countDown()
            }
        }).build()
        network.retire()
        network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = observedBase,
            onInvalidated = { assertTrue(cancelledResolve.await(5, TimeUnit.SECONDS)) })
        val api = api()
        val firstBatch = catalog(JSONObject().put("tracks", JSONArray().put(song("local")))
            .put("sourceWarnings", JSONArray().put(JSONObject().put("reason", "YOUTUBE_RESOLVE_PARTIAL"))))
        val ids = listOf("local", "remote")
        server.enqueue(response(firstBatch))
        server.enqueue(response(JSONObject().put("ok", false).put("error", "SOURCE_UNAVAILABLE"), 503))
        assertEquals(listOf("local"), api.resolveSongs(ids).map { it.id })
        assertTrue(network.isActive)
        repeat(2) { take() }

        server.enqueue(response(firstBatch))
        server.enqueue(response(JSONObject().put("ok", false).put("error", "ACCOUNT_MISMATCH"), 409))
        val failure = assertThrows(ApiFailure::class.java) { api.resolveSongs(ids) }
        assertEquals(Failure.SESSION_EXPIRED, failure.failure)
        assertEquals(409, failure.httpStatus)
        assertEquals("ACCOUNT_MISMATCH", failure.code)
        assertFalse(network.isActive)
    }

    @Test fun malformedModernEnvelopeAndLanguageTypesNeverBecomeFakeEmptySuccess() {
        val api = api()
        server.enqueue(response(JSONObject().put("code", 200).put("data", JSONObject().put("playlists", JSONArray()))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.playlists() }.failure); take()
        server.enqueue(response(songPage(JSONArray().put(song(language = 7)))))
        assertEquals(Failure.INVALID_RESPONSE, assertThrows(ApiFailure::class.java) { api.songs("", 0) }.failure)
    }

    @Test fun legacyMusicFakesStillSupportTheNewFilterOverloads() {
        val expected = SongPage(emptyList(), 50, false)
        val albums = AlbumPage(emptyList(), 20, false)
        val fake = object : MusicApi {
            override fun songs(query: String, offset: Int) = expected
            override fun favorites() = emptyList<Song>()
            override fun albums(offset: Int) = albums
        }
        assertSame(expected, fake.songs("", 0, "zh"))
        assertSame(albums, fake.albums(0, "en"))
    }
}
