package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.ui.clientNoticeMessageRes
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class InstanceVersionCompatibilityTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient

    @Before
    fun setup() {
        val certificate = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val tlsServer = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply {
            useHttps(tlsServer.sslSocketFactory(), false)
            start()
        }
        base = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .build()
    }

    @After
    fun teardown() {
        server.shutdown()
        base.dispatcher.executorService.shutdownNow()
        base.connectionPool.evictAll()
    }

    private fun jsonResponse(body: String, code: Int = 200) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun api(clientVersion: String = "1.1.0"): FlareTuneApi {
        val network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
        return FlareTuneApi(network, clientVersion = clientVersion)
    }

    @Test
    fun upgradeRequiredFromStatusAndBusiness503MapsToServerUpgradeRequired() {
        val client = api("1.1.0")

        // 200 /api/instance/status with state = upgrade_required
        server.enqueue(
            jsonResponse(
                """{"ok":true,"data":{"state":"upgrade_required","schemaVersion":1,"targetVersion":2,"serverVersion":"1.1.0","requiredDbVersion":"1.1.0","minClientVersion":"1.1.0"}}""",
            ),
        )
        val statusErr = assertThrows(ApiFailure::class.java) { client.checkReady() }
        assertEquals(Failure.SERVER_UPGRADE_REQUIRED, statusErr.failure)
        assertEquals("UPGRADE_REQUIRED", statusErr.code)

        // 503 business endpoint with nested error.code == UPGRADE_REQUIRED (server v1.1.0 format)
        server.enqueue(
            jsonResponse(
                """{"ok":false,"error":{"code":"UPGRADE_REQUIRED","message":"Database upgrade required","serverVersion":"1.1.0","requiredDbVersion":"1.1.0","schemaVersion":1,"targetVersion":2},"message":"Database upgrade required"}""",
                code = 503,
            ),
        )
        val nestedErr = assertThrows(ApiFailure::class.java) { client.favorites() }
        assertEquals(Failure.SERVER_UPGRADE_REQUIRED, nestedErr.failure)
        assertEquals(503, nestedErr.httpStatus)
        assertEquals("UPGRADE_REQUIRED", nestedErr.code)

        // 503 business endpoint with flat error == UPGRADE_REQUIRED (compatibility fallback)
        server.enqueue(
            jsonResponse(
                """{"ok":false,"error":"UPGRADE_REQUIRED","message":"Database upgrade required"}""",
                code = 503,
            ),
        )
        val flatErr = assertThrows(ApiFailure::class.java) { client.favorites() }
        assertEquals(Failure.SERVER_UPGRADE_REQUIRED, flatErr.failure)
        assertEquals(503, flatErr.httpStatus)
        assertEquals("UPGRADE_REQUIRED", flatErr.code)

        // 503 /api/instance/status with state == upgrade_required
        server.enqueue(
            jsonResponse(
                """{"ok":false,"state":"upgrade_required","message":"Upgrade required"}""",
                code = 503,
            ),
        )
        val status503Err = assertThrows(ApiFailure::class.java) { client.checkReady() }
        assertEquals(Failure.SERVER_UPGRADE_REQUIRED, status503Err.failure)
    }

    @Test
    fun legacyMissingOrOlderServerVersionsNeverHardBlock() {
        val client = api("1.1.3")

        // Old server response without serverVersion field: soft pass with null metadata.
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready","schemaVersion":1,"targetVersion":1}}"""))
        assertEquals(null, client.checkReady().serverVersion)

        // Older minor generation.
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"state":"ready","schemaVersion":1,"targetVersion":1,"serverVersion":"1.0.4"}}"""),
        )
        assertEquals("1.0.4", client.checkReady().serverVersion)

        // Older major generation.
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"state":"ready","serverVersion":"0.9.9"}}"""),
        )
        assertEquals("0.9.9", client.checkReady().serverVersion)
    }

    @Test
    fun writeForbiddenMapsToForbidden() {
        val client = api("1.1.0")

        // 403 on write request (including legacy CSRF or role check) maps to FORBIDDEN
        server.enqueue(
            jsonResponse(
                """{"ok":false,"error":"FORBIDDEN","message":"Invalid CSRF token"}""",
                code = 403,
            ),
        )
        val csrfErr = assertThrows(ApiFailure::class.java) { client.logout() }
        assertEquals(Failure.FORBIDDEN, csrfErr.failure)
        assertEquals(403, csrfErr.httpStatus)

        server.enqueue(
            jsonResponse(
                """{"ok":false,"error":"FORBIDDEN","message":"Administrator role required"}""",
                code = 403,
            ),
        )
        val roleErr = assertThrows(ApiFailure::class.java) { client.logout() }
        assertEquals(Failure.FORBIDDEN, roleErr.failure)

        server.enqueue(
            jsonResponse(
                """{"ok":false,"error":"FORBIDDEN","message":"Invalid CSRF token"}""",
                code = 403,
            ),
        )
        val getErr = assertThrows(ApiFailure::class.java) { client.favorites() }
        assertEquals(Failure.FORBIDDEN, getErr.failure)
    }

    @Test
    fun higherMinClientVersionOrNewerServerGenerationIsSoftAllowed() {
        val client = api("1.1.0")

        server.enqueue(
            jsonResponse(
                """{"ok":true,"data":{"state":"ready","schemaVersion":2,"targetVersion":2,"serverVersion":"1.1.2","minClientVersion":"9.9.9"}}""",
            ),
        )
        assertEquals("1.1.2", client.checkReady().serverVersion)

        server.enqueue(
            jsonResponse(
                """{"ok":true,"data":{"state":"ready","schemaVersion":3,"targetVersion":3,"serverVersion":"1.2.0","minClientVersion":"1.2.0"}}""",
            ),
        )
        assertEquals("1.2.0", client.checkReady().serverVersion)

        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"state":"ready","serverVersion":"1.3.0"}}"""),
        )
        assertEquals("1.3.0", client.checkReady().serverVersion)
    }

    @Test
    fun clientApiVersionParsesOptionalPositiveIntAndDefaultsToOne() {
        val client = api("1.2.0")

        // Missing field (e.g. existing 1.1.2 server) defaults to 1
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready","serverVersion":"1.1.2"}}"""))
        assertEquals(1, client.checkReady().clientApiVersion)

        // Invalid values (null, 0, negative, string, fractional, boolean) default to 1
        for (raw in listOf("null", "0", "-3", "\"2\"", "1.5", "true")) {
            server.enqueue(
                jsonResponse("""{"ok":true,"data":{"state":"ready","serverVersion":"1.1.2","clientApiVersion":$raw}}"""),
            )
            assertEquals("raw=$raw should default to 1", 1, client.checkReady().clientApiVersion)
        }

        // Valid positive integer is preserved
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"state":"ready","serverVersion":"2.0.0","clientApiVersion":2}}"""),
        )
        assertEquals(2, client.checkReady().clientApiVersion)
    }

    @Test
    fun softCompatComparesHiddenClientApiVersionAndUsesApiComboKey() {
        assertEquals(null, evaluateServerCompatibility(null))
        assertEquals(null, evaluateServerCompatibility(0))
        assertEquals(null, evaluateServerCompatibility(-1))
        assertEquals(null, evaluateServerCompatibility(ADAPTED_CLIENT_API_VERSION))

        val newer = evaluateServerCompatibility(ADAPTED_CLIENT_API_VERSION + 1, serverVersion = "2.0.0")!!
        assertEquals(ServerVersionDirection.SERVER_NEWER, newer.direction)
        assertEquals("${ADAPTED_CLIENT_API_VERSION + 1}::$ADAPTED_CLIENT_API_VERSION", newer.comboKey)
        assertEquals("2.0.0", newer.serverVersion)

        val older = evaluateServerCompatibility(1, serverVersion = "1.1.2", adaptedApiVersion = 2)!!
        assertEquals(ServerVersionDirection.SERVER_OLDER, older.direction)
        assertEquals("1::2", older.comboKey)

        // Missing serverApiVersion defaults to 1, which is older than adapted=2
        val missingWithNewerClient = evaluateServerCompatibility(null, adaptedApiVersion = 2)!!
        assertEquals(ServerVersionDirection.SERVER_OLDER, missingWithNewerClient.direction)
        assertEquals("1::2", missingWithNewerClient.comboKey)
    }

    @Test
    fun sameGenerationServerSucceedsForReleaseAndDebugClientsAndExposesVersions() = runBlocking {
        for (clientVer in listOf("1.1.0", "1.1.0-debug")) {
            val client = api(clientVer)
            server.enqueue(
                jsonResponse(
                    """{"ok":true,"data":{"state":"ready","schemaVersion":2,"targetVersion":2,"serverVersion":"1.1.3","requiredDbVersion":"1.1.0","minClientVersion":"1.1.0"}}""",
                ),
            )
            val result = client.checkInstance()
            assertEquals("1.1.3", result.serverVersion)
            assertEquals("1.1.0", result.minClientVersion)
        }

        // ConnectionManager.checkInstance forwards version metadata without version hard locks
        val manager = ConnectionManager(MemorySessions(), base)
        server.enqueue(
            jsonResponse(
                """{"ok":true,"data":{"state":"ready","schemaVersion":2,"targetVersion":2,"serverVersion":"1.1.0","minClientVersion":"1.1.0","clientApiVersion":3}}""",
            ),
        )
        val probe = manager.checkInstance(server.url("/").toString())
        assertEquals("1.1.0", probe.serverVersion)
        assertEquals("1.1.0", probe.minClientVersion)
        assertEquals(3, probe.clientApiVersion)

        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"state":"upgrade_required","schemaVersion":1,"targetVersion":2,"serverVersion":"1.1.0"}}"""),
        )
        val upgradeErr = assertThrows(ApiFailure::class.java) {
            runBlocking { manager.checkInstance(server.url("/").toString()) }
        }
        assertEquals(Failure.SERVER_UPGRADE_REQUIRED, upgradeErr.failure)
    }

    @Test
    fun serverUpgradeNoticeResolvesToDedicatedStringResource() {
        assertEquals(
            R.string.ft_notice_server_upgrade_required,
            clientNoticeMessageRes(ClientNotice.SERVER_UPGRADE_REQUIRED),
        )
    }
}
