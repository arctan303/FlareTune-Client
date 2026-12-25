package com.arcinks.flaretune

import android.content.Context
import android.util.Base64
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.item
import com.arcinks.flaretune.playback.song
import com.arcinks.flaretune.playback.toSingleNextBundle
import com.arcinks.flaretune.playback.toSingleNextSong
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogAdminEditTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var network: SessionNetwork
    private val token = "A".repeat(43)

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
    private fun envelope(data: JSONObject) = JSONObject().put("ok", true).put("data", data)
    private fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS)!!

    private fun authenticatedApi(role: String?): Pair<FlareTuneApi, AuthSession> {
        val user = JSONObject().put("accountId", "acc-1").put("username", "admin").put("displayName", "Admin")
        if (role != null) user.put("role", role)
        server.enqueue(
            response(envelope(JSONObject().put("authenticated", true).put("mustChangePassword", false)
                .put("csrfToken", "csrf-admin").put("user", user)))
                .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=$token; Path=/; Secure; HttpOnly; Max-Age=3600"),
        )
        val api = FlareTuneApi(network)
        val session = api.login("admin", "secret")
        take()
        return api to session
    }

    @Test fun sessionParsesAdminRoleAndDefaultsLegacyMemberRole() {
        val (_, adminSession) = authenticatedApi("admin")
        assertEquals("admin", adminSession.account.role)
        assertTrue(adminSession.account.isAdmin)

        val (_, memberSession) = authenticatedApi(null)
        assertEquals("member", memberSession.account.role)
        assertFalse(memberSession.account.isAdmin)
    }

    @Test fun sessionStorePersistsRoleAndReadsLegacySnapshotWithoutRole() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("catalog_role_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = SessionCipher { key }
        val store = AndroidSessionStore(prefs, cipher)

        val adminKey = SavedAccount.key("https://music.example", "acc-admin")
        store.writeAccounts(
            SavedAccountsSnapshot(
                accounts = listOf(
                    SavedAccount(adminKey, "https://music.example", "acc-admin", "boss", "Boss", "cookie", 10L, false, role = "admin"),
                ),
                activeAccountKey = adminKey,
            ),
        )
        val loaded = store.readAccounts()
        assertEquals("admin", loaded.accounts.single().role)

        // Legacy payload without "role" field defaults safely to "member".
        val legacyAccount = JSONObject()
            .put("accountKey", adminKey)
            .put("origin", "https://music.example")
            .put("accountId", "acc-admin")
            .put("username", "boss")
            .put("displayName", "Boss")
            .put("cookie", "cookie")
            .put("lastUsedAt", 10L)
            .put("needsReauth", false)
        val legacyBlob = Base64.encodeToString(
            cipher.encrypt(
                JSONObject().put("version", 2).put("accounts", JSONArray().put(legacyAccount))
                    .put("activeAccountKey", adminKey).toString().toByteArray(Charsets.UTF_8),
            ),
            Base64.NO_WRAP,
        )
        prefs.edit().putString("encrypted_accounts_v2", legacyBlob).commit()
        assertEquals("member", store.readAccounts().accounts.single().role)
    }

    @Test fun songCanAdminEditCatalogMatchesWebContract() {
        assertTrue(Song("trk_loc_1", "Local", audioUrl = "https://music.example/media/1.mp3").canAdminEditCatalog)
        assertTrue(Song("trk_youtube_abc", "Cataloged YT", audioUrl = "https://music.example/media/2.mp3", cataloged = true).canAdminEditCatalog)
        assertFalse(Song("trk_youtube_abc", "Uncataloged YT", audioUrl = "https://music.example/media/2.mp3", cataloged = false).canAdminEditCatalog)
        assertFalse(Song("trk_youtube_abc", "Unknown YT", audioUrl = "https://music.example/media/2.mp3", cataloged = null).canAdminEditCatalog)
        assertFalse(Song("yt:dQw4w9WgXcQ", "Raw YT", audioUrl = "https://music.example/media/3.mp3", cataloged = true).canAdminEditCatalog)

        // Media3 MediaItem and single-next Bundle must preserve cataloged flag for full-screen player menu
        val ytCataloged = Song("trk_youtube_abc", "Cataloged YT", "Artist", "Album", 180.0, "https://music.example/media/2.mp3", cataloged = true)
        val roundTripped = ytCataloged.item().song()
        assertEquals(true, roundTripped.cataloged)
        assertTrue(roundTripped.canAdminEditCatalog)
        val singleNext = ytCataloged.toSingleNextBundle().toSingleNextSong()
        assertEquals(true, singleNext?.cataloged)
        assertTrue(singleNext?.canAdminEditCatalog == true)
    }

    @Test fun updateCatalogTrackSendsFullFieldsForLocalAndNeverSendsArtistOrAlbumForThirdParty() {
        val (api, _) = authenticatedApi("admin")

        // Local track: sends title, artist, album, language, expectedUpdatedAt
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("id", "trk_loc_1")
                        .put("title", "New Title")
                        .put("artist", "New Artist")
                        .put("album", "New Album")
                        .put("language", "zh")
                        .put("mediaUrl", "/media/trk_loc_1.mp3")
                        .put("updatedAt", "2026-12-16T12:01:00Z"),
                ),
            ),
        )
        val localUpdated = api.updateCatalogTrack(
            "trk_loc_1",
            CatalogTrackPatch(
                title = "New Title",
                artist = "New Artist",
                album = "New Album",
                language = "zh",
                updateLanguage = true,
                expectedUpdatedAt = "2026-12-16T12:00:00Z",
            ),
        )
        val localReq = take()
        assertEquals("PUT", localReq.method)
        assertEquals("/api/admin/catalog/tracks/trk_loc_1", localReq.path)
        val localBody = JSONObject(localReq.body.readUtf8())
        assertEquals("New Title", localBody.getString("title"))
        assertEquals("New Artist", localBody.getString("artist"))
        assertEquals("New Album", localBody.getString("album"))
        assertEquals("zh", localBody.getString("language"))
        assertEquals("2026-12-16T12:00:00Z", localBody.getString("expectedUpdatedAt"))
        assertEquals("New Title", localUpdated.title)

        // Third-party track: MUST omit artist/artistIds/artistCredits/album/albumId even if caller passed them.
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("id", "trk_youtube_xyz")
                        .put("title", "Cleaned YT Title")
                        .put("artist", "Original Channel")
                        .put("album", "Original Release")
                        .put("language", "ja")
                        .put("cataloged", true)
                        .put("mediaUrl", "/media/trk_youtube_xyz.mp3")
                        .put("updatedAt", "2026-12-16T12:02:00Z"),
                ),
            ),
        )
        val ytUpdated = api.updateCatalogTrack(
            "trk_youtube_xyz",
            CatalogTrackPatch(
                title = "Cleaned YT Title",
                artist = "Should Be Dropped",
                album = "Should Be Dropped",
                language = "ja",
                updateLanguage = true,
                expectedUpdatedAt = "2026-12-16T12:00:00Z",
            ),
        )
        val ytReq = take()
        assertEquals("PUT", ytReq.method)
        assertEquals("/api/admin/catalog/tracks/trk_youtube_xyz", ytReq.path)
        val ytBody = JSONObject(ytReq.body.readUtf8())
        assertEquals("Cleaned YT Title", ytBody.getString("title"))
        assertEquals("ja", ytBody.getString("language"))
        assertEquals("2026-12-16T12:00:00Z", ytBody.getString("expectedUpdatedAt"))
        assertEquals("Should Be Dropped", ytBody.getString("artist"))
        assertEquals("Should Be Dropped", ytBody.getString("album"))
        assertFalse(ytBody.has("artistIds"))
        assertFalse(ytBody.has("artistCredits"))
        assertFalse(ytBody.has("albumId"))
        assertEquals("Cleaned YT Title", ytUpdated.title)
        assertEquals(true, ytUpdated.cataloged)
    }

    @Test fun updateCatalogArtistDisplayNameSendsPatchAndSurfaces409Conflict() {
        val (api, _) = authenticatedApi("admin")

        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("id", "art_loc_1")
                        .put("originalName", "Raw Name")
                        .put("displayName", "Display Name")
                        .put("updatedAt", "2026-12-16T12:05:00Z"),
                ),
            ),
        )
        val saved = api.updateCatalogArtistDisplayName("art_loc_1", "Display Name", "2026-12-16T12:00:00Z")
        val patchReq = take()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/admin/catalog/artists/art_loc_1", patchReq.path)
        val patchBody = JSONObject(patchReq.body.readUtf8())
        assertEquals("Display Name", patchBody.getString("displayName"))
        assertEquals("2026-12-16T12:00:00Z", patchBody.getString("expectedUpdatedAt"))
        assertEquals("Display Name", saved.displayName)

        // 409 conflict
        server.enqueue(
            response(JSONObject().put("ok", false).put("error", "REVISION_CONFLICT"), status = 409),
        )
        val error = assertThrows(ApiFailure::class.java) {
            api.updateCatalogArtistDisplayName("art_loc_1", "Stale Name", "2026-12-16T12:00:00Z")
        }
        assertEquals(409, error.httpStatus)
    }

    @Test fun localCatalogSearchUploadCoverAndStructuredPatchMatchServerContract() {
        val (api, _) = authenticatedApi("admin")

        // 1. Local artist search forces source=local and filters out any non-local rows
        server.enqueue(
            response(
                envelope(
                    JSONObject().put(
                        "artists",
                        JSONArray()
                            .put(JSONObject().put("id", "art_loc_1").put("name", "Local Artist").put("displayName", "Local Display").put("source", "local"))
                            .put(JSONObject().put("id", "art_youtube_1").put("name", "YT Artist").put("source", "youtube")),
                    ),
                ),
            ),
        )
        val artists = api.searchLocalCatalogArtists("Local")
        val artistReq = take()
        assertTrue(artistReq.path!!.startsWith("/api/admin/catalog/artists?"))
        assertTrue(artistReq.path!!.contains("source=local"))
        assertEquals(listOf(CatalogEntityCandidate("art_loc_1", "Local Display", null, "local")), artists)

        // 2. Local album search forces source=local
        server.enqueue(
            response(
                envelope(
                    JSONObject().put(
                        "albums",
                        JSONArray().put(
                            JSONObject().put("id", "alb_loc_1").put("title", "Raw Album").put("displayName", "Local Album")
                                .put("artist", "Local Display").put("source", "local"),
                        ),
                    ),
                ),
            ),
        )
        val albums = api.searchLocalCatalogAlbums("Album")
        val albumReq = take()
        assertTrue(albumReq.path!!.startsWith("/api/admin/catalog/albums?"))
        assertTrue(albumReq.path!!.contains("source=local"))
        assertEquals(listOf(CatalogEntityCandidate("alb_loc_1", "Local Album", "Local Display", "local")), albums)

        // 3. Cover upload sends PUT /api/admin/catalog/media/cover/<16hex>.webp + exact headers
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("path", "cover/0123456789abcdef.webp")
                        .put("url", "/media/covers/0123456789abcdef.webp"),
                ),
                status = 201,
            ),
        )
        val coverRef = api.uploadCatalogCover(bytes, "image/webp")
        val uploadReq = take()
        assertEquals("PUT", uploadReq.method)
        assertTrue(uploadReq.path!!.matches(Regex("/api/admin/catalog/media/cover/[0-9a-f]{16}\\.webp")))
        assertEquals("image/webp", uploadReq.getHeader("Content-Type")?.substringBefore(";"))
        assertEquals("5", uploadReq.getHeader("X-FlareTune-Media-Size"))
        assertEquals("cover/0123456789abcdef.webp", coverRef)

        // 4. Structured local track patch sends artistIds, albumId, coverRef
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("id", "trk_loc_1")
                        .put("title", "Structured Song")
                        .put("artist", "Local Display")
                        .put("album", "Local Album")
                        .put("coverUrl", "/media/covers/0123456789abcdef.webp")
                        .put("mediaUrl", "/media/trk_loc_1.mp3"),
                ),
            ),
        )
        api.updateCatalogTrack(
            "trk_loc_1",
            CatalogTrackPatch(
                artistIds = listOf("art_loc_1", "art_loc_2"),
                albumId = "alb_loc_1",
                updateAlbumId = true,
                coverRef = coverRef,
                updateCoverRef = true,
                expectedUpdatedAt = "rev-1",
            ),
        )
        val structuredBody = JSONObject(take().body.readUtf8())
        assertEquals(2, structuredBody.getJSONArray("artistIds").length())
        assertEquals("art_loc_1", structuredBody.getJSONArray("artistIds").getString(0))
        assertEquals("alb_loc_1", structuredBody.getString("albumId"))
        assertEquals(coverRef, structuredBody.getString("coverRef"))

        // 5. Third-party track supports coverRef = null (remove/reset) while still omitting artistIds/albumId
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put("id", "trk_youtube_xyz")
                        .put("title", "YT Song")
                        .put("cataloged", true)
                        .put("mediaUrl", "/media/trk_youtube_xyz.mp3"),
                ),
            ),
        )
        api.updateCatalogTrack(
            "trk_youtube_xyz",
            CatalogTrackPatch(
                artistIds = listOf("art_loc_1"),
                albumId = "alb_loc_1",
                updateAlbumId = true,
                coverRef = null,
                updateCoverRef = true,
                expectedUpdatedAt = "rev-2",
            ),
        )
        val ytBody = JSONObject(take().body.readUtf8())
        assertTrue(ytBody.has("coverRef") && ytBody.isNull("coverRef"))
        assertEquals("art_loc_1", ytBody.getJSONArray("artistIds").getString(0))
        assertEquals("alb_loc_1", ytBody.getString("albumId"))
    }

    @Test fun artistsSearchParsesMergedFlag() {
        val (api, _) = authenticatedApi("admin")
        server.enqueue(
            response(
                envelope(
                    JSONObject()
                        .put(
                            "artists",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "art_youtube_1")
                                    .put("name", "Merged Star")
                                    .put("source", "youtube")
                                    .put("merged", true),
                            ),
                        )
                        .put("nextOffset", 1)
                        .put("hasMore", false),
                ),
            ),
        )
        val page = api.artists("Merged", 0, "all")
        take()
        assertTrue(page.artists.single().merged)
        assertTrue(page.artists.single().isMergedMultiSource)
    }

    @Test fun localCatalogSearchFallsBackWhenDisplayNameIsEmptyStringAndSupportsCreate() {
        val (api, _) = authenticatedApi("admin")

        // Server returns displayName: "" for artists/albums without custom display names.
        server.enqueue(
            response(
                envelope(
                    JSONObject().put(
                        "artists",
                        JSONArray().put(
                            JSONObject().put("id", "art_loc_jay").put("name", "周杰伦")
                                .put("originalName", "周杰伦").put("displayName", "").put("source", "local"),
                        ),
                    ),
                ),
            ),
        )
        val artists = api.searchLocalCatalogArtists("周杰伦")
        take()
        assertEquals(listOf(CatalogEntityCandidate("art_loc_jay", "周杰伦", null, "local")), artists)

        server.enqueue(
            response(
                envelope(
                    JSONObject().put(
                        "albums",
                        JSONArray().put(
                            JSONObject().put("id", "alb_loc_jay").put("title", "范特西")
                                .put("originalName", "范特西").put("displayName", "")
                                .put("artist", "周杰伦").put("source", "local"),
                        ),
                    ),
                ),
            ),
        )
        val albums = api.searchLocalCatalogAlbums("范特西")
        take()
        assertEquals(listOf(CatalogEntityCandidate("alb_loc_jay", "范特西", "周杰伦", "local")), albums)

        // Create local artist
        server.enqueue(
            response(
                envelope(JSONObject().put("id", "art_loc_new").put("name", "新歌手").put("displayName", "")),
                status = 201,
            ),
        )
        val createdArtist = api.createLocalCatalogArtist("新歌手")
        val createArtistReq = take()
        assertEquals("POST", createArtistReq.method)
        assertEquals("/api/admin/catalog/artists", createArtistReq.path)
        assertEquals("新歌手", JSONObject(createArtistReq.body.readUtf8()).getString("name"))
        assertEquals(CatalogEntityCandidate("art_loc_new", "新歌手", null, "local"), createdArtist)

        // Create local album
        server.enqueue(
            response(
                envelope(JSONObject().put("id", "alb_loc_new").put("title", "新专辑").put("displayName", "").put("artist", "新歌手")),
                status = 201,
            ),
        )
        val createdAlbum = api.createLocalCatalogAlbum("新专辑", "art_loc_new")
        val createAlbumReq = take()
        assertEquals("POST", createAlbumReq.method)
        assertEquals("/api/admin/catalog/albums", createAlbumReq.path)
        val albumBody = JSONObject(createAlbumReq.body.readUtf8())
        assertEquals("新专辑", albumBody.getString("title"))
        assertEquals("art_loc_new", albumBody.getString("artistId"))
        assertEquals(CatalogEntityCandidate("alb_loc_new", "新专辑", "新歌手", "local"), createdAlbum)
    }
}
