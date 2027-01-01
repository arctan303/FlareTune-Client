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
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

data class ActiveConnection(
    val network: SessionNetwork,
    val api: AccountApi,
    @Volatile var auth: AuthSession,
    @Volatile var serverVersion: String? = null,
    @Volatile var serverApiVersion: Int = DEFAULT_CLIENT_API_VERSION,
)

data class InstanceProbeResult(
    val origin: String,
    val googleEnabled: Boolean = false,
    val googleNativeEnabled: Boolean = false,
    val serverVersion: String? = null,
    val minClientVersion: String? = null,
    val clientApiVersion: Int = DEFAULT_CLIENT_API_VERSION,
)

interface Connections {
    val current: ActiveConnection?
    val lastOrigin: String
    val invalidations: SharedFlow<ClientNotice>
    val savedAccounts: List<SavedAccountSummary> get() = emptyList()
    val activeAccountKey: String? get() = current?.let { SavedAccount.key(it.network.address.origin, it.auth.account.id) }
    val selectedAccountKey: String? get() = activeAccountKey
    suspend fun restore(): ActiveConnection?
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
    fun selectLocalAccount(accountKey: String): SavedAccountSummary? = null
    suspend fun verifySelectedAccount(): ActiveConnection? = restore()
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
    private val onAccountRevoked: (HistoryIdentity) -> Unit = {},
) : Connections {
    private val httpClient by lazy { baseClient ?: OkHttpClient() }
    private val lock = Any()
    private var generation = 0L
    private var selectionSet = false
    private var selectedKey: String? = null
    private var addReturnKey: String? = null
    // Storage failures must not make an explicitly removed/expired credential usable again in this process.
    private val quarantined = mutableSetOf<String>()
    @Volatile override var current: ActiveConnection? = null
        private set
    override val lastOrigin get() = synchronized(lock) { store.lastOrigin }
    override val activeAccountKey: String? get() = synchronized(lock) {
        current?.takeIf { it.network.isActive }?.let { SavedAccount.key(it.network.address.origin, it.auth.account.id) }
    }
    override val selectedAccountKey: String? get() = synchronized(lock) { selected() }
    override val savedAccounts: List<SavedAccountSummary> get() = synchronized(lock) {
        val active = activeAccountKey
        store.readAccounts().accounts.sortedByDescending { it.lastUsedAt }.map {
            val isQuarantined = it.accountKey in quarantined
            val needsReauth = it.needsReauth || isQuarantined
            val hasLocalSession = !needsReauth && !it.mustChangePassword && !it.isRestricted && it.cookie != null
            SavedAccountSummary(
                accountKey = it.accountKey,
                origin = it.origin,
                accountId = it.accountId,
                username = it.username,
                displayName = it.displayName,
                active = active == it.accountKey,
                needsReauth = needsReauth,
                avatarUrl = it.avatarUrl,
                restriction = it.restriction,
                mustChangePassword = it.mustChangePassword,
                hasLocalSession = hasLocalSession,
                role = it.role,
            )
        }
    }
    private val events = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 8)
    override val invalidations: SharedFlow<ClientNotice> = events

    private fun selected(): String? = if (selectionSet) selectedKey else store.readAccounts().activeAccountKey
    private fun select(key: String?) {
        selectionSet = true
        selectedKey = key
    }

    private fun restoreKey(snapshot: SavedAccountsSnapshot): String? =
        if (selectionSet) selectedKey else snapshot.activeAccountKey
    private fun newNetwork(address: InstanceAddress, cookie: String? = null) =
        SessionNetwork(address, cookie, httpClient, ::invalidate)

    private fun markReauth(key: String) {
        quarantined += key
        val old = store.readAccounts()
        store.writeAccounts(old.copy(accounts = old.accounts.map {
            if (it.accountKey == key) it.copy(cookie = null, needsReauth = true) else it
        }))
    }

    private fun markRestricted(key: String, restriction: AccountRestriction) {
        quarantined += key
        val old = store.readAccounts()
        store.writeAccounts(old.copy(accounts = old.accounts.map {
            if (it.accountKey == key) it.copy(cookie = null, needsReauth = true, restriction = restriction) else it
        }))
    }

    private fun invalidate(network: SessionNetwork) {
        synchronized(lock) {
            val old = current?.takeIf { it.network === network } ?: return
            val key = SavedAccount.key(old.network.address.origin, old.auth.account.id)
            generation++
            current = null
            select(key)
            network.retire()
            try { markReauth(key) } catch (_: Exception) { /* Retired in memory; startup always verifies with server. */ }
        }
        events.tryEmit(ClientNotice.SESSION_EXPIRED)
    }

    private fun begin(key: String?): Long {
        generation++
        current?.network?.retire()
        current = null
        select(key)
        return generation
    }

    private fun commit(ticket: Long, network: SessionNetwork, api: FlareTuneApi, auth: AuthSession,
        restored: SavedAccount? = null, serverVersion: String? = null,
        serverApiVersion: Int = DEFAULT_CLIENT_API_VERSION): ActiveConnection = synchronized(lock) {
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
            auth.mustChangePassword, account.role, AccountRestriction.NONE)
        store.writeAccounts(SavedAccountsSnapshot(old.accounts.filterNot {
            it.accountKey == key || (restored != null && it.accountKey == restored.accountKey)
        } + saved, key))
        select(key)
        quarantined.remove(key)
        addReturnKey = null
        val updatedAuth = auth.copy(account = account.copy(avatarUrl = resolvedAvatar))
        network.bindAccount(account.id)
        ActiveConnection(network, api, updatedAuth, serverVersion, serverApiVersion).also { current = it }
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
                    serverVersion = status.serverVersion,
                    minClientVersion = status.minClientVersion,
                    clientApiVersion = status.clientApiVersion,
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
                val ready = api.checkReady()
                commit(ticket, network, api, signIn(api), serverVersion = ready.serverVersion, serverApiVersion = ready.clientApiVersion)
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

    override suspend fun switchAccount(accountKey: String): ActiveConnection? {
        val captured = synchronized(lock) { prepareRestore(accountKey) }
        return restoreCaptured(captured)
    }

    override fun selectLocalAccount(accountKey: String): SavedAccountSummary? = synchronized(lock) {
        val old = store.readAccounts()
        val record = old.accounts.find { it.accountKey == accountKey } ?: return@synchronized null
        begin(accountKey)
        if (old.activeAccountKey != accountKey) {
            store.writeAccounts(old.copy(activeAccountKey = accountKey))
        }
        if (store.lastOrigin != record.origin) store.lastOrigin = record.origin
        val isQuarantined = record.accountKey in quarantined
        val needsReauth = record.needsReauth || isQuarantined
        val hasLocalSession = !needsReauth && !record.mustChangePassword && !record.isRestricted && record.cookie != null
        SavedAccountSummary(
            accountKey = record.accountKey,
            origin = record.origin,
            accountId = record.accountId,
            username = record.username,
            displayName = record.displayName,
            active = false,
            needsReauth = needsReauth,
            avatarUrl = record.avatarUrl,
            restriction = record.restriction,
            mustChangePassword = record.mustChangePassword,
            hasLocalSession = hasLocalSession,
            role = record.role,
        )
    }

    override suspend fun verifySelectedAccount(): ActiveConnection? = restore()

    private suspend fun restoreCaptured(captured: Pair<SavedAccount, Long>): ActiveConnection? = withContext(ioDispatcher) {
        val (saved, ticket) = captured
        synchronized(lock) { checkTicket(ticket) }
        val cookie = saved.cookie
        if (saved.needsReauth || saved.isRestricted || cookie == null) return@withContext null
        val network = newNetwork(InstanceAddress.parse(saved.origin), cookie)
        try {
            val api = FlareTuneApi(network)
            val ready = api.checkReady()
            val auth = (api.observeSession(saved.accountId) ?: throw ApiFailure(Failure.SESSION_EXPIRED))
                .also(api::installObservedSession)
            commit(ticket, network, api, auth, saved, serverVersion = ready.serverVersion, serverApiVersion = ready.clientApiVersion)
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
