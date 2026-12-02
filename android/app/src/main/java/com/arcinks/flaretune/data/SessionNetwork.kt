package com.arcinks.flaretune.data

import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import org.json.JSONObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

const val SESSION_COOKIE_NAME = "__Host-ft_session"
internal const val PLAYBACK_VERIFICATION_HEADER = "X-FlareTune-Android-Verify-Playback"
internal object OfflineReadyProbe

class SessionCookieJar(private val address: InstanceAddress, saved: String? = null) : CookieJar {
    @Volatile var active: Boolean = true
        private set
    private val savedCredential = saved?.let { Cookie.parse(address.url, it) }?.takeIf(::wellFormed)
    private var cookie: Cookie? = savedCredential?.takeIf(::valid)
    private fun wellFormed(value: Cookie) = value.name == SESSION_COOKIE_NAME && value.secure && value.httpOnly &&
        value.hostOnly && value.domain == address.url.host && value.path == "/" &&
        value.value.matches(Regex("[A-Za-z0-9_-]{43}"))
    private fun valid(value: Cookie) = wellFormed(value) && value.expiresAt > System.currentTimeMillis()

    @Synchronized fun savedCredentialExpired(): Boolean =
        serialized() == null && savedCredential?.let { it.persistent && it.expiresAt <= System.currentTimeMillis() } == true

    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!active || !address.sameOrigin(url)) return
        cookies.filter { it.name == SESSION_COOKIE_NAME }.lastOrNull()?.let { cookie = it.takeIf(::valid) }
    }
    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (active && address.sameOrigin(url)) listOfNotNull(cookie?.takeIf(::valid)) else emptyList()
    @Synchronized fun serialized(): String? = if (active) cookie?.takeIf(::valid)?.toString() else null
    @Synchronized fun retire() { active = false; cookie = null }
}

class SessionNetwork(
    val address: InstanceAddress,
    savedCookie: String? = null,
    baseClient: OkHttpClient = OkHttpClient(),
    private val onInvalidated: (SessionNetwork) -> Unit = {},
) {
    val jar = SessionCookieJar(address, savedCookie)
    val isActive get() = jar.active
    private val verified = MutableStateFlow(true)
    val onlineVerified = verified.asStateFlow()
    @Volatile private var expectedAccount: String? = null

    internal fun setOnlineVerified(value: Boolean) { verified.value = value }
    internal fun bindAccount(accountId: String) { expectedAccount = accountId }

    private val common = baseClient.newBuilder()
        .dispatcher(Dispatcher()).connectionPool(ConnectionPool())
        .cookieJar(jar).connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (!isActive) throw ApiFailure(Failure.RETIRED)
            val request = chain.request()
            if (!request.url.isHttps) throw IOException("HTTPS required")
            val verification = address.sameOrigin(request.url) && (
                (request.url.encodedPath == "/api/auth/session" && request.header("X-FlareTune-Offline-Device") != null) ||
                    (request.url.encodedPath == "/api/instance/status" && request.tag(OfflineReadyProbe::class.java) != null)
                )
            if (!onlineVerified.value && !verification) throw ApiFailure(Failure.NETWORK)
            val response = chain.proceed(request)
            val sameOrigin = address.sameOrigin(response.request.url)
            val markedMediaConflict = response.request.url.encodedPath.startsWith("/media/") &&
                (expectedAccount != null || request.header("X-FlareTune-Expected-Account") != null) &&
                response.header("X-FlareTune-Session-State") in setOf("account_changed", "ACCOUNT_MISMATCH")
            val identityChanged = sameOrigin && response.code == 409 &&
                (markedMediaConflict || isAccountChanged(response))
            val invalidSession = !verification && sameOrigin &&
                response.request.url.encodedPath !in setOf("/api/auth/login", "/api/auth/google/exchange", "/api/auth/google/status") &&
                (response.code == 401 || identityChanged)
            if (invalidSession) {
                if (identityChanged) retire()
                onInvalidated(this)
            }
            // The media recovery path trusts this marker only when our transport classifies the
            // final response. Redirect targets and intermediary headers cannot grant it.
            response.newBuilder().removeHeader(PLAYBACK_VERIFICATION_HEADER).apply {
                if (invalidSession && response.code == 401 && request.tag(PlaybackRequest::class.java) != null) {
                    header(PLAYBACK_VERIFICATION_HEADER, "1")
                }
            }.build()
        }.addNetworkInterceptor { chain ->
            val request = chain.request()
            val account = expectedAccount
            if (address.sameOrigin(request.url) && account != null && request.url.encodedPath.startsWith("/media/")) {
                chain.proceed(request.newBuilder().header("X-FlareTune-Expected-Account", account).build())
            } else if (!address.sameOrigin(request.url) && request.header("X-FlareTune-Expected-Account") != null) {
                chain.proceed(request.newBuilder().removeHeader("X-FlareTune-Expected-Account").build())
            } else chain.proceed(request)
        }.build()
    val apiClient: OkHttpClient = common.newBuilder().followRedirects(false).followSslRedirects(false).build()
    val mediaClient: OkHttpClient = common.newBuilder().apply {
        interceptors().add(0, okhttp3.Interceptor { chain ->
            chain.proceed(chain.request().newBuilder().tag(PlaybackRequest::class.java, PlaybackRequest).build())
        })
    }.followRedirects(true).followSslRedirects(false).build()
    fun retire() {
        jar.retire()
        setOnlineVerified(false)
        // Closing pooled TLS sockets writes close_notify; run off the caller thread so UI actions never trigger NetworkOnMainThreadException.
        try {
            common.dispatcher.executorService.execute {
                common.dispatcher.cancelAll()
                common.connectionPool.evictAll()
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Executor already shutting down; jar retirement has already invalidated this session.
        }
    }
}

private object PlaybackRequest

private fun isAccountChanged(response: okhttp3.Response): Boolean = try {
    val body = JSONObject(response.peekBody(4096).string())
    body.opt("error") in setOf("ACCOUNT_MISMATCH", "account_changed") ||
        body.opt("code") in setOf("ACCOUNT_MISMATCH", "account_changed")
} catch (_: Exception) { false }
