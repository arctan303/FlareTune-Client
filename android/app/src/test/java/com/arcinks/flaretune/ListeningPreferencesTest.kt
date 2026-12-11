package com.arcinks.flaretune

import com.arcinks.flaretune.data.FlareTuneApi
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.HistoryStorage
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.JsonListeningPreferencesStore
import com.arcinks.flaretune.data.ListeningPreferenceChange
import com.arcinks.flaretune.data.ListeningPreferences
import com.arcinks.flaretune.data.SESSION_COOKIE_NAME
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.data.SongClickAction
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class ListeningPreferencesTest {
    @Test fun deviceFallbackIsPartitionedByInstanceAndAccount() {
        val storage = object : HistoryStorage {
            private val values = mutableMapOf<String, String>()
            override fun read(key: String) = values[key]
            override fun write(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
        }
        val preferences = JsonListeningPreferencesStore(storage)
        val alice = HistoryIdentity("https://example.com", "alice")
        val changed = ListeningPreferences(SongClickAction.REPLACE, showLyricInterludes = false)
        preferences.write(alice, changed)
        assertEquals(changed, preferences.read(alice))
        assertEquals(ListeningPreferences(), preferences.read(HistoryIdentity("https://example.com", "bob")))
        assertEquals(ListeningPreferences(), preferences.read(HistoryIdentity("https://other.example.com", "alice")))
        preferences.clear(alice)
        assertEquals(ListeningPreferences(), preferences.read(alice))
    }

    @Test fun preferencesUseASignedInAccountAndPatchASingleTypedField() {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName(InetAddress.getLoopbackAddress().hostAddress!!)
            .addSubjectAlternativeName("localhost")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.start()
            val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
            val address = InstanceAddress.parse(server.url("/").toString())
            val api = FlareTuneApi(SessionNetwork(address, baseClient = client))
            fun successful(data: String) = MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"ok":true,"data":$data}""")

            server.enqueue(successful("""{"authenticated":true,"mustChangePassword":false,"csrfToken":"test-csrf",
                "user":{"accountId":"alice","username":"alice","displayName":"Alice"}}""")
                .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=tok-1; Path=/; Secure; HttpOnly; Max-Age=3600"))
            api.login("alice", "pw")
            server.takeRequest()

            server.enqueue(successful("""{"preferences":{"songClickAction":"future","showLyricInterludes":false}}"""))
            assertEquals(ListeningPreferences(SongClickAction.INSERT, false), api.getListeningPreferences())
            val read = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/account/listening-preferences", read.path)
            assertEquals("alice", read.getHeader("X-FlareTune-Expected-Account"))

            server.enqueue(successful("""{"showLyricInterludes":false}"""))
            assertTrue(api.saveListeningPreference(ListeningPreferenceChange.LyricInterludes(false)))
            val write = server.takeRequest()
            assertEquals("PATCH", write.method)
            assertEquals("/api/account/listening-preferences", write.path)
            assertEquals("alice", write.getHeader("X-FlareTune-Expected-Account"))
            assertEquals("test-csrf", write.getHeader("X-CSRF-Token"))
            assertEquals(address.origin, write.getHeader("Origin"))
            val body = JSONObject(write.body.readUtf8())
            assertEquals(1, body.length())
            assertEquals(false, body.get("showLyricInterludes"))

            server.enqueue(MockResponse().setResponseCode(404))
            assertNull(api.getListeningPreferences())
            server.enqueue(MockResponse().setResponseCode(404))
            assertFalse(api.saveListeningPreference(ListeningPreferenceChange.SongClick(SongClickAction.REPLACE)))
        }
    }
}
