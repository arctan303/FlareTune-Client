package com.arcinks.flaretune

import android.content.Context
import android.util.Base64
import com.arcinks.flaretune.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class MultiAccountSessionStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("session_secure_v1", Context.MODE_PRIVATE)
    private val cipher get() = SessionCipher { SecretKeySpec(ByteArray(32) { 41 }, "AES") }
    private val cookie = "$SESSION_COOKIE_NAME=${"A".repeat(43)}; Path=/; Secure; HttpOnly; Max-Age=3600"
    @Before fun clear() { prefs.edit().clear().commit() }
    private fun account(origin: String, id: String) = SavedAccount(
        SavedAccount.key(origin, id), origin, id, "user-$id", "Listener $id", cookie, 123L)

    private fun legacyAccount(origin: String) = SavedAccount(
        SavedAccount.key(origin, ""), InstanceAddress.parse(origin).origin, "", "", "", cookie)

    /** The v1.0.0 writer's v2 envelope, including its original encryption and fields. */
    private fun seedV100Accounts(active: String, vararg accounts: SavedAccount): String {
        val rows = JSONArray()
        accounts.forEach { account ->
            rows.put(JSONObject().put("accountKey", account.accountKey).put("origin", account.origin)
                .put("accountId", account.accountId).put("username", account.username).put("displayName", account.displayName)
                .put("cookie", account.cookie ?: "").put("lastUsedAt", account.lastUsedAt).put("needsReauth", account.needsReauth)
                .put("avatarUrl", account.avatarUrl ?: ""))
        }
        val plain = JSONObject().put("version", 2).put("accounts", rows).put("activeAccountKey", active)
        val encrypted = Base64.encodeToString(cipher.encrypt(plain.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        assertTrue(prefs.edit().putString("encrypted_accounts_v2", encrypted).commit())
        return encrypted
    }

    @Test fun legacyEncryptedSessionKeyIsNotMigratedAndEmptyStoreStartsClean() {
        val old = JSONObject().put("origin", "https://music.example/").put("cookie", cookie).toString().toByteArray()
        val encrypted = Base64.encodeToString(cipher.encrypt(old), Base64.NO_WRAP)
        prefs.edit().putString("encrypted_session", encrypted).putString("last_origin", "https://music.example").commit()
        val store = AndroidSessionStore(context, cipher)
        val snapshot = store.readAccounts()
        assertTrue(snapshot.accounts.isEmpty())
        assertNull(snapshot.activeAccountKey)
        assertFalse(prefs.contains("encrypted_accounts_v2"))
        assertEquals("https://music.example", store.lastOrigin)
    }

    @Test fun allAccountMetadataAndCookiesAreEncryptedAndRoundTripAcrossInstances() {
        val first = account("https://music.example", "one")
        val second = account("https://music.example", "two")
        val third = account("https://other.example:8443", "one").copy(cookie = null, needsReauth = true)
        val expected = SavedAccountsSnapshot(listOf(first, second, third), second.accountKey)
        AndroidSessionStore(context, cipher).writeAccounts(expected)
        val encoded = prefs.getString("encrypted_accounts_v2", null)!!
        val storedBytes = Base64.decode(encoded, Base64.NO_WRAP)
        assertFalse(storedBytes.toString(Charsets.ISO_8859_1).contains(first.username))
        assertEquals(setOf("encrypted_accounts_v2"), prefs.all.keys)
        val json = JSONObject(cipher.decrypt(storedBytes).toString(Charsets.UTF_8))
        assertEquals(2, json.getInt("version"))
        assertEquals(3, json.getJSONArray("accounts").length())
        assertFalse(json.toString().contains("password"))
        assertEquals(expected, AndroidSessionStore(context, cipher).readAccounts())
        assertEquals(second.cookie, AndroidSessionStore(context, cipher).readAccounts().accounts
            .single { it.accountKey == second.accountKey }.cookie)
        AndroidSessionStore(context, cipher).writeAccounts(expected.copy(accounts = listOf(first, third), activeAccountKey = first.accountKey))
        assertEquals(listOf(first, third), AndroidSessionStore(context, cipher).readAccounts().accounts)
    }

    @Test fun blankAccountIdIsRejectedWithoutWeakeningExistingAccounts() {
        val first = account("https://music.example", "one")
        val store = AndroidSessionStore(context, cipher)
        store.writeAccounts(SavedAccountsSnapshot(listOf(first), first.accountKey))
        assertThrows(ApiFailure::class.java) {
            val invalid = SavedAccount(SavedAccount.key(first.origin, ""), first.origin, "", "user", "User", cookie, 1L)
            store.writeAccounts(SavedAccountsSnapshot(listOf(invalid), invalid.accountKey))
        }
        assertEquals(listOf(first), store.readAccounts().accounts)
    }

    @Test fun mixedV100EnvelopeRestoresItsVerifiedSelectionAndKeepsOtherIdentities() = runBlocking<Unit> {
        val first = account("https://music.example", "one")
        val second = account(first.origin, "two").copy(cookie = cookie.replace("A".repeat(43), "B".repeat(43)))
        val third = account("https://other.example:8443", "one")
        val encrypted = seedV100Accounts(second.accountKey, first, legacyAccount(first.origin), second, third)
        val store = AndroidSessionStore(context, cipher)
        val manager = ConnectionManager(store, OkHttpClient.Builder().addInterceptor { error("Unexpected network request") }.build())

        val restored = requireNotNull(manager.restoreLocal())
        assertEquals(second.accountId, restored.auth.account.id)
        assertEquals(second.cookie?.substringBefore(';'), restored.network.jar.serialized()?.substringBefore(';'))
        assertFalse(restored.network.onlineVerified.value)
        assertEquals(SavedAccountsSnapshot(listOf(first, second, third), second.accountKey), store.readAccounts())
        assertEquals(encrypted, prefs.getString("encrypted_accounts_v2", null))
    }

    @Test fun selectedV100PlaceholderPrefillsOnlyItsOriginUntilAnExplicitAccountSwitch() = runBlocking<Unit> {
        val legacy = legacyAccount("https://music.example:8443/")
        val first = account(legacy.origin, "one")
        val second = account("https://other.example", "one").copy(cookie = cookie.replace("A".repeat(43), "B".repeat(43)))
        val encrypted = seedV100Accounts(legacy.accountKey, first, legacy, second)
        val store = AndroidSessionStore(context, cipher)
        store.lastOrigin = "https://last.example"
        val calls = mutableListOf<String>()
        val base = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("other.example", request.url.host)
            calls += request.url.encodedPath
            val body = when (request.url.encodedPath) {
                "/api/instance/status" -> """{"ok":true,"data":{"state":"ready"}}"""
                "/api/auth/session" -> """{"ok":true,"data":{"authenticated":true,"csrfToken":"fixture","user":{"accountId":"one","username":"user-one","displayName":"Listener one"}}}"""
                else -> error("Unexpected request path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val manager = ConnectionManager(store, base)

        assertNull(manager.restoreLocal())
        assertNull(manager.restore())
        assertNull(manager.current)
        assertNull(manager.activeAccountKey)
        assertNull(manager.selectedAccountKey)
        assertEquals(legacy.origin, manager.lastOrigin)
        assertEquals("https://last.example", store.lastOrigin)
        assertEquals(setOf(first.accountKey, second.accountKey), manager.savedAccounts.map { it.accountKey }.toSet())
        assertTrue(calls.isEmpty())
        assertEquals(encrypted, prefs.getString("encrypted_accounts_v2", null))

        val switched = requireNotNull(manager.switchAccount(second.accountKey))
        assertEquals(listOf("/api/instance/status", "/api/auth/session"), calls)
        assertEquals(second.accountKey, manager.activeAccountKey)
        assertEquals(second.cookie?.substringBefore(';'), switched.network.jar.serialized()?.substringBefore(';'))
        assertEquals(first, store.readAccounts().accounts.single { it.accountKey == first.accountKey })
        assertEquals(setOf(first.accountKey, second.accountKey), store.readAccounts().accounts.map { it.accountKey }.toSet())
        assertEquals(second.origin, manager.lastOrigin)
    }

    @Test fun placeholderHandlingDoesNotAcceptWhitespaceIdsOrMismatchedKeys() {
        val first = account("https://music.example", "one")
        val legacy = legacyAccount(first.origin)
        val whitespace = legacy.copy(accountId = " ", accountKey = SavedAccount.key(first.origin, " "))
        val store = AndroidSessionStore(context, cipher)
        for (invalid in listOf(whitespace, legacy.copy(accountKey = first.accountKey))) {
            val encrypted = seedV100Accounts(first.accountKey, first, invalid)
            val error = assertThrows(ApiFailure::class.java) { store.readAccounts() }
            assertEquals(Failure.STORAGE, error.failure)
            assertEquals(encrypted, prefs.getString("encrypted_accounts_v2", null))
        }
    }

    @Test fun ciphertextTamperingAndWrongKeyFailClosedWithoutErasingTheOriginal() {
        val first = account("https://music.example", "one")
        AndroidSessionStore(context, cipher).writeAccounts(SavedAccountsSnapshot(listOf(first), first.accountKey))
        val encoded = prefs.getString("encrypted_accounts_v2", null)!!
        val wrongKey = SessionCipher { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
        assertThrows(ApiFailure::class.java) { AndroidSessionStore(context, wrongKey).readAccounts() }
        assertEquals(encoded, prefs.getString("encrypted_accounts_v2", null))
        val changed = Base64.decode(encoded, Base64.NO_WRAP).apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        prefs.edit().putString("encrypted_accounts_v2", Base64.encodeToString(changed, Base64.NO_WRAP)).commit()
        assertThrows(ApiFailure::class.java) { AndroidSessionStore(context, cipher).readAccounts() }
        assertNull(AndroidSessionStore(context, cipher).runCatching { readAccounts() }.getOrNull())
    }

    @Test fun inconsistentAccountKeyIsRejectedBeforeReplacingExistingAccounts() {
        val first = account("https://music.example", "one")
        val store = AndroidSessionStore(context, cipher)
        store.writeAccounts(SavedAccountsSnapshot(listOf(first), first.accountKey))
        assertThrows(ApiFailure::class.java) {
            store.writeAccounts(SavedAccountsSnapshot(listOf(first.copy(accountKey = "wrong")), "wrong"))
        }
        assertEquals(listOf(first), store.readAccounts().accounts)
    }
}
