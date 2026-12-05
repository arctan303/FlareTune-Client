package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.ClientNotice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

data class ActiveConnection(val network: SessionNetwork, val api: AccountApi, @Volatile var auth: AuthSession)

enum class OfflineSessionVerification { VERIFIED, UNREACHABLE, REAUTHENTICATE, REVOKED, RETIRED }

data class InstanceProbeResult(
    val origin: String,
    val googleEnabled: Boolean = false,
    val googleNativeEnabled: Boolean = false,
)

interface Connections {
    val current: ActiveConnection?
    val lastOrigin: String
    val invalidations: SharedFlow<ClientNotice>
    val savedAccounts: List<SavedAccountSummary> get() = emptyList()
    val activeAccountKey: String? get() = current?.let { SavedAccount.key(it.network.address.origin, it.auth.account.id) }
    val selectedAccountKey: String? get() = activeAccountKey
    suspend fun restore(): ActiveConnection?
    suspend fun restoreLocal(): ActiveConnection? = restore()
    suspend fun verifyRestored(connection: ActiveConnection): OfflineSessionVerification = OfflineSessionVerification.VERIFIED
    suspend fun checkInstance(address: String): InstanceProbeResult =
        InstanceProbeResult(InstanceAddress.parse(address).origin)
    /** Optional sign-in capability; never a prerequisite for entering password credentials. */
    suspend fun probeGoogleStatus(address: String): InstanceProbeResult? = null
    suspend fun login(address: String, username: String, password: String): ActiveConnection
    suspend fun loginWithGoogle(address: String, code: String, codeVerifier: String): ActiveConnection =
        throw ApiFailure(Failure.GOOGLE_UNAVAILABLE)
    suspend fun changePassword(current: String, replacement: String)
    suspend fun logout()
    fun beginAddAccount() {}
    suspend fun cancelAddAccount(): ActiveConnection? = current
    suspend fun switchAccount(accountKey: String): ActiveConnection? = null
    suspend fun removeSavedAccount(accountKey: String) {}
    fun updateActiveAccountProfile(
        displayName: String? = null,
        avatarUrl: String? = null,
        updateAvatar: Boolean = false,
        avatarRevision: Long? = null,
    ) {}
}

class ConnectionManager(
    private val store: SessionStore,
    baseClient: OkHttpClient? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onOfflineAccountRevoked: (HistoryIdentity) -> Unit = {},
    private val enableOfflineRecovery: Boolean = false,
) : Connections {
    private val httpClient by lazy { baseClient ?: OkHttpClient() }
    private val lock = Any()
    private var generation = 0L
    private var selectionSet = false
    private var selectedKey: String? = null
    private var addReturnKey: String? = null
    private var legacyReauthOrigin: String? = null
    // Storage failures must not make an explicitly removed/expired credential usable again in this process.
    private val quarantined = mutableSetOf<String>()
    private val localRecovery = mutableSetOf<SessionNetwork>()
    private val localRestoreLock = Mutex()
    private val verificationLock = Mutex()
    private val mutableVerificationRequests = MutableStateFlow<ActiveConnection?>(null)
    val verificationRequests = mutableVerificationRequests.asStateFlow()
    private val mutableVerificationEpochs = MutableStateFlow(0L)
    val verificationEpochs = mutableVerificationEpochs.asStateFlow()
    private val mutableActiveConnections = MutableStateFlow<ActiveConnection?>(null)
    val activeConnections = mutableActiveConnections.asStateFlow()
    @Volatile override var current: ActiveConnection? = null
        private set(value) {
            field = value
            mutableActiveConnections.value = value
        }
    override val lastOrigin get() = synchronized(lock) { legacyReauthOrigin ?: store.lastOrigin }
    override val activeAccountKey: String? get() = synchronized(lock) {
        current?.takeIf { it.network.isActive }?.let { SavedAccount.key(it.network.address.origin, it.auth.account.id) }
    }
    override val selectedAccountKey: String? get() = synchronized(lock) { selected() }
    override val savedAccounts: List<SavedAccountSummary> get() = synchronized(lock) {
        val active = activeAccountKey
        store.readAccounts().accounts.sortedByDescending { it.lastUsedAt }.map {
            SavedAccountSummary(it.accountKey, it.origin, it.accountId, it.username, it.displayName,
                active == it.accountKey, it.needsReauth || it.accountKey in quarantined, it.avatarUrl)
        }
    }
    private val events = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 8)
    override val invalidations: SharedFlow<ClientNotice> = events

    private fun selected(): String? = if (selectionSet) selectedKey else store.readAccounts().activeAccountKey
    private fun select(key: String?) {
        selectionSet = true
        selectedKey = key
        legacyReauthOrigin = null
    }

    private fun restoreKey(snapshot: SavedAccountsSnapshot): String? {
        if (selectionSet) return selectedKey
        legacyReauthOrigin = snapshot.legacyReauthOrigin
        return snapshot.activeAccountKey
    }
    private fun newNetwork(address: InstanceAddress, cookie: String? = null) =
        SessionNetwork(address, cookie, httpClient, ::invalidate)

    private fun markReauth(key: String) {
        quarantined += key
        val old = store.readAccounts()
        store.writeAccounts(old.copy(accounts = old.accounts.map {
            if (it.accountKey == key) it.copy(cookie = null, needsReauth = true) else it
        }))
    }

    private fun invalidate(network: SessionNetwork) {
        synchronized(lock) {
            val old = current?.takeIf { it.network === network } ?: return
            // A generic 401 cannot distinguish a temporary auth failure from a disabled
            // account. Suspend upstream work while the account-bound probe resolves it.
            if (network.isActive && network in localRecovery) {
                network.setOnlineVerified(false)
                mutableVerificationRequests.value = old
                mutableVerificationEpochs.value++
                return
            }
            val key = SavedAccount.key(old.network.address.origin, old.auth.account.id)
            generation++
            current = null
            select(key)
            localRecovery.remove(network)
            network.retire()
            try { markReauth(key) } catch (_: Exception) { /* Retired in memory; startup always verifies with server. */ }
        }
        events.tryEmit(ClientNotice.SESSION_EXPIRED)
    }

    private fun begin(key: String?): Long {
        generation++
        current?.network?.retire()
        current = null
        localRecovery.clear()
        mutableVerificationRequests.value = null
        select(key)
        return generation
    }

    private fun commit(ticket: Long, network: SessionNetwork, api: FlareTuneApi, auth: AuthSession,
        restored: SavedAccount? = null): ActiveConnection = synchronized(lock) {
        if (ticket != generation || !network.isActive) { network.retire(); throw ApiFailure(Failure.RETIRED) }
        // A valid cookie for a different server account is still an identity failure.
        if (restored != null && restored.accountId != auth.account.id)
            throw ApiFailure(Failure.SESSION_EXPIRED)
        val cookie = network.jar.serialized() ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        val account = auth.account
        val key = SavedAccount.key(network.address.origin, account.id)
        val old = store.readAccounts()
        val existing = old.accounts.find { it.accountKey == key }
        val existingAvatar = existing?.avatarUrl
        val resolvedAvatar = if (restored != null) account.avatarUrl else (account.avatarUrl ?: existingAvatar)
        val saved = SavedAccount(key, network.address.origin, account.id, account.username, account.displayName,
            cookie, maxOf(System.currentTimeMillis(), (old.accounts.maxOfOrNull { it.lastUsedAt } ?: 0L) + 1L), false, resolvedAvatar,
            existing?.offlineDeviceToken, auth.mustChangePassword)
        store.writeAccounts(SavedAccountsSnapshot(old.accounts.filterNot {
            it.accountKey == key || (restored != null && it.accountKey == restored.accountKey)
        } + saved, key))
        select(key)
        quarantined.remove(key)
        addReturnKey = null
        val updatedAuth = auth.copy(account = account.copy(avatarUrl = resolvedAvatar))
        network.bindAccount(account.id)
        if (enableOfflineRecovery) localRecovery += network
        ActiveConnection(network, api, updatedAuth).also { current = it }
    }

    override fun updateActiveAccountProfile(
        displayName: String?,
        avatarUrl: String?,
        updateAvatar: Boolean,
        avatarRevision: Long?,
    ) {
        synchronized(lock) {
            val activeConn = current?.takeIf { it.network.isActive } ?: return
            val key = SavedAccount.key(activeConn.network.address.origin, activeConn.auth.account.id)
            val prevAccount = activeConn.auth.account
            val nextDisplayName = displayName ?: prevAccount.displayName
            val nextAvatarUrl = if (updateAvatar) avatarUrl else prevAccount.avatarUrl
            val nextAvatarRevision = avatarRevision ?: prevAccount.avatarRevision
            val updatedAccount = prevAccount.copy(
                displayName = nextDisplayName,
                avatarUrl = nextAvatarUrl,
                avatarRevision = nextAvatarRevision,
            )
            activeConn.auth = activeConn.auth.copy(account = updatedAccount)
            runCatching {
                val old = store.readAccounts()
                store.writeAccounts(old.copy(accounts = old.accounts.map { saved ->
                    if (saved.accountKey == key) {
                        saved.copy(displayName = nextDisplayName, avatarUrl = nextAvatarUrl)
                    } else saved
                }))
            }
        }
    }

    // Claim the user's intent before the first suspension. A queued IO continuation must never
    // claim a newer generation after a later logout, switch or add-account action has already run.
    private fun checkTicket(ticket: Long) {
        if (ticket != generation) throw ApiFailure(Failure.RETIRED)
    }

    override suspend fun checkInstance(address: String): InstanceProbeResult {
        val normalized = InstanceAddress.parse(address)
        return withContext(ioDispatcher) {
            val network = newNetwork(normalized)
            try {
                val status = FlareTuneApi(network).checkInstance()
                InstanceProbeResult(
                    origin = normalized.origin,
                    googleEnabled = status.googleEnabled,
                    googleNativeEnabled = status.googleNativeEnabled,
                )
            } finally {
                network.retire()
            }
        }
    }

    override suspend fun probeGoogleStatus(address: String): InstanceProbeResult {
        val normalized = InstanceAddress.parse(address)
        return withContext(ioDispatcher) {
            val network = newNetwork(normalized)
            try {
                val status = FlareTuneApi(network).probeGoogleStatus()
                InstanceProbeResult(normalized.origin, status.googleEnabled, status.googleNativeEnabled)
            } finally {
                network.retire()
            }
        }
    }

    override suspend fun login(address: String, username: String, password: String): ActiveConnection =
        authenticate(address) { api -> api.login(username, password) }

    override suspend fun loginWithGoogle(address: String, code: String, codeVerifier: String): ActiveConnection =
        authenticate(address) { api -> api.exchangeGoogleLogin(code, codeVerifier) }

    private suspend fun authenticate(address: String, signIn: (FlareTuneApi) -> AuthSession): ActiveConnection {
        val normalized = InstanceAddress.parse(address)
        val ticket = synchronized(lock) {
            val ticket = begin(null)
            store.lastOrigin = normalized.origin
            ticket
        }
        return withContext(ioDispatcher) {
            synchronized(lock) { checkTicket(ticket) }
            val network = newNetwork(normalized)
            try {
                val api = FlareTuneApi(network)
                api.checkReady()
                commit(ticket, network, api, signIn(api))
            } catch (error: Exception) {
                network.retire()
                synchronized(lock) {
                    checkTicket(ticket)
                    current = null
                }
                throw error
            }
        }
    }

    override fun beginAddAccount() = synchronized(lock) {
        // Calling twice from a retained UI does not replace the original cancel destination.
        if (addReturnKey == null) addReturnKey = activeAccountKey ?: selected()
        begin(null)
        Unit
    }

    /** Captures the selection generation and its saved credentials under the connection lock. */
    private fun prepareRestore(accountKey: String, old: SavedAccountsSnapshot = store.readAccounts()): Pair<SavedAccount, Long> {
        val record = old.accounts.find { it.accountKey == accountKey } ?: throw ApiFailure(Failure.REQUEST)
        val saved = if (accountKey in quarantined) record.copy(cookie = null, needsReauth = true) else record
        val ticket = begin(accountKey)
        if (saved != record || old.activeAccountKey != accountKey) {
            store.writeAccounts(old.copy(accounts = old.accounts.map { if (it.accountKey == accountKey) saved else it }, activeAccountKey = accountKey))
        }
        if (store.lastOrigin != saved.origin) store.lastOrigin = saved.origin
        return saved to ticket
    }

    override suspend fun cancelAddAccount(): ActiveConnection? {
        val captured = synchronized(lock) {
            val key = addReturnKey
            addReturnKey = null
            if (key == null) { begin(null); return null }
            prepareRestore(key)
        }
        return restoreCaptured(captured)
    }

    override suspend fun restore(): ActiveConnection? {
        val captured = synchronized(lock) {
            current?.takeIf { it.network.isActive }?.let { return it }
            if (selectionSet && selectedKey == null) return null
            val accounts = store.readAccounts()
            val key = restoreKey(accounts) ?: return null
            prepareRestore(key, accounts)
        }
        return restoreCaptured(captured)
    }

    override suspend fun restoreLocal(): ActiveConnection? {
        val requestedGeneration = synchronized(lock) { generation }
        return withContext(ioDispatcher) {
            localRestoreLock.withLock {
                val captured = synchronized(lock) {
                    // The Activity and download job may share an already restored connection.
                    current?.takeIf { it.network.isActive }?.let { return@withContext it }
                    if (requestedGeneration != generation) return@withContext null
                    val accounts = store.readAccounts()
                    val key = restoreKey(accounts) ?: return@withContext null
                    val pending = prepareRestore(key, accounts)
                    val (saved, _) = pending
                    if (saved.mustChangePassword) return@synchronized pending
                    if (saved.needsReauth || saved.cookie == null) return@withContext null
                    val network = newNetwork(InstanceAddress.parse(saved.origin), saved.cookie)
                    network.setOnlineVerified(false)
                    network.bindAccount(saved.accountId)
                    val auth = AuthSession(Account(saved.accountId, saved.username, saved.displayName, saved.avatarUrl), "", false)
                    localRecovery += network
                    return@withContext ActiveConnection(network, FlareTuneApi(network), auth).also { current = it }
                }
                // A restricted account must go online to complete verification.
                restoreCaptured(captured)
            }
        }
    }

    override suspend fun verifyRestored(connection: ActiveConnection): OfflineSessionVerification = withContext(ioDispatcher) {
        verificationLock.withLock { verifyCurrent(connection) }
    }

    /** An auth or session failure on the current account suspends online work and wakes the verification loop. */
    internal fun requestVerification(connection: ActiveConnection) {
        synchronized(lock) {
            if (current !== connection || !connection.network.isActive || connection.network !in localRecovery) return
            connection.network.setOnlineVerified(false)
            mutableVerificationRequests.value = connection
            mutableVerificationEpochs.value++
        }
    }

    /** A single browse/upstream failure asks the verification loop to probe without pre-emptively flipping the app offline. */
    internal fun requestConnectivityRecheck(connection: ActiveConnection) {
        synchronized(lock) {
            if (current !== connection || !connection.network.isActive || connection.network !in localRecovery) return
            mutableVerificationRequests.value = connection
            mutableVerificationEpochs.value++
        }
    }

    private suspend fun verifyCurrent(connection: ActiveConnection): OfflineSessionVerification {
        val api = connection.api as? FlareTuneApi ?: return OfflineSessionVerification.VERIFIED
        val origin = connection.network.address.origin
        val account = connection.auth.account.id
        val key = SavedAccount.key(origin, account)
        val proof = synchronized(lock) {
            if (current !== connection || !connection.network.isActive) return OfflineSessionVerification.RETIRED
            localRecovery += connection.network
            store.readAccounts().accounts.firstOrNull { it.accountKey == key }?.offlineDeviceToken
        }
        val observed = try {
            val result = api.observeSession(account, proof)
            if (result.anonymous && result.auth == null && result.accountState == null &&
                connection.network.jar.savedCredentialExpired()) {
                api.checkOfflineReady()
                result.copy(accountState = "reauthenticate")
            } else result
        } catch (error: ApiFailure) {
            if (error.httpStatus == 409 && error.code in setOf("ACCOUNT_MISMATCH", "account_changed"))
                SessionObservation(null, null, "reauthenticate") else null
        }
        currentCoroutineContext().ensureActive()
        if (observed == null) return temporarilyUnavailable(connection)
        return synchronized(lock) {
            if (current !== connection || !connection.network.isActive) return@synchronized OfflineSessionVerification.RETIRED
            val auth = observed.auth
            val revoked = observed.accountState in setOf("disabled", "deleted")
            val mismatch = auth != null && auth.account.id != account
            if (revoked || mismatch || observed.accountState == "reauthenticate" || auth?.mustChangePassword == true) {
                begin(key)
                if (revoked) onOfflineAccountRevoked(HistoryIdentity(origin, account))
                try { markReauth(key) } finally { events.tryEmit(ClientNotice.SESSION_EXPIRED) }
                return@synchronized if (revoked) OfflineSessionVerification.REVOKED else OfflineSessionVerification.REAUTHENTICATE
            }
            if (auth == null) return@synchronized temporarilyUnavailable(connection)
            val cookie = connection.network.jar.serialized() ?: return@synchronized temporarilyUnavailable(connection)
            val old = store.readAccounts()
            store.writeAccounts(old.copy(accounts = old.accounts.map { saved ->
                if (saved.accountKey != key) saved else saved.copy(
                    username = auth.account.username, displayName = auth.account.displayName, avatarUrl = auth.account.avatarUrl,
                    cookie = cookie, offlineDeviceToken = observed.token ?: saved.offlineDeviceToken,
                )
            }))
            // Do not publish authority until both the expected-account request header and CSRF
            // state correspond to the verified account in this generation.
            api.installObservedSession(auth)
            connection.auth = auth
            connection.network.setOnlineVerified(true)
            mutableVerificationRequests.value = null
            OfflineSessionVerification.VERIFIED
        }
    }

    private fun temporarilyUnavailable(connection: ActiveConnection): OfflineSessionVerification = synchronized(lock) {
        if (current !== connection || !connection.network.isActive) return@synchronized OfflineSessionVerification.RETIRED
        connection.network.setOnlineVerified(false)
        OfflineSessionVerification.UNREACHABLE
    }

    override suspend fun switchAccount(accountKey: String): ActiveConnection? {
        val captured = synchronized(lock) { prepareRestore(accountKey) }
        return restoreCaptured(captured)
    }

    private suspend fun restoreCaptured(captured: Pair<SavedAccount, Long>): ActiveConnection? = withContext(ioDispatcher) {
        val (saved, ticket) = captured
        synchronized(lock) { checkTicket(ticket) }
        val cookie = saved.cookie
        if (saved.needsReauth || cookie == null) return@withContext null
        val network = newNetwork(InstanceAddress.parse(saved.origin), cookie)
        try {
            val api = FlareTuneApi(network)
            api.checkReady()
            val proof = saved.offlineDeviceToken
            val auth = if (proof == null) api.restore() else {
                val observation = api.observeSession(saved.accountId, proof)
                if (observation.accountState in setOf("disabled", "deleted")) synchronized(lock) {
                    checkTicket(ticket)
                    onOfflineAccountRevoked(HistoryIdentity(saved.origin, saved.accountId))
                    throw ApiFailure(Failure.SESSION_EXPIRED)
                }
                (observation.auth ?: throw ApiFailure(Failure.SESSION_EXPIRED)).also(api::installObservedSession)
            }
            commit(ticket, network, api, auth, saved)
        } catch (error: Exception) {
            network.retire()
            synchronized(lock) {
                checkTicket(ticket)
                current = null
                if (error is ApiFailure && error.failure == Failure.SESSION_EXPIRED) markReauth(saved.accountKey)
            }
            if (error is ApiFailure && error.failure == Failure.SESSION_EXPIRED) null else throw error
        }
    }

    override suspend fun removeSavedAccount(accountKey: String) {
        // This action is entirely local: complete its atomic deletion before any suspension or
        // later authentication intent can run, rather than queueing an identity-changing begin().
        synchronized(lock) {
            val old = store.readAccounts()
            if (old.accounts.none { it.accountKey == accountKey }) return
            if (activeAccountKey == accountKey || selected() == accountKey) begin(null)
            else if (current == null) generation++ // An unfinished login has no known identity yet.
            if (addReturnKey == accountKey) addReturnKey = null
            quarantined += accountKey
            store.writeAccounts(SavedAccountsSnapshot(old.accounts.filterNot { it.accountKey == accountKey },
                old.activeAccountKey.takeUnless { it == accountKey }))
        }
    }

    override suspend fun changePassword(current: String, replacement: String) {
        val (connection, ticket) = synchronized(lock) {
            (this@ConnectionManager.current ?: throw ApiFailure(Failure.SESSION_EXPIRED)) to ++generation
        }
        withContext(ioDispatcher) {
            synchronized(lock) {
                checkTicket(ticket)
                if (this@ConnectionManager.current !== connection) throw ApiFailure(Failure.RETIRED)
            }
            connection.api.changePassword(current, replacement)
            synchronized(lock) {
                checkTicket(ticket)
                if (this@ConnectionManager.current !== connection) throw ApiFailure(Failure.RETIRED)
                val key = SavedAccount.key(connection.network.address.origin, connection.auth.account.id)
                begin(key)
                markReauth(key)
            }
        }
    }

    private data class LogoutCapture(val connection: ActiveConnection?, val cookie: String?, val clearError: Exception?)

    override suspend fun logout() {
        val (capture, ticket) = synchronized(lock) {
            val old = current
            val key = activeAccountKey ?: selected()
            val cookie = old?.network?.jar?.serialized()
            val ticket = begin(null)
            addReturnKey = null
            if (key != null) quarantined += key
            var clearError: Exception? = null
            try {
                val saved = store.readAccounts()
                store.writeAccounts(SavedAccountsSnapshot(saved.accounts.filterNot { it.accountKey == key }, null))
            } catch (error: Exception) { clearError = error }
            LogoutCapture(old, cookie, clearError) to ticket
        }
        withContext(ioDispatcher) {
            synchronized(lock) { checkTicket(ticket) }
            val old = capture.connection
            val cookie = capture.cookie
            if (old != null && cookie != null) {
                // Only the captured origin/account/cookie is revoked; completion never changes
                // local state, even if a newer login starts while this HTTP request is in flight.
                val request = Request.Builder().url(old.network.address.endpoint("/api/auth/logout"))
                    .header("Cookie", cookie.substringBefore(';'))
                    .header("Origin", old.network.address.origin).header("X-Requested-With", "FlareTune")
                    .header("X-CSRF-Token", old.auth.csrfToken)
                    .header("X-FlareTune-Expected-Account", old.auth.account.id)
                    .post("{}".toRequestBody("application/json".toMediaType())).build()
                try {
                    httpClient.newBuilder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false)
                        .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build().newCall(request).execute().close()
                } catch (_: Exception) { /* Local logout is complete even if revocation is unreachable. */ }
            }
            capture.clearError?.let { throw it }
        }
    }
}
