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
import java.util.concurrent.ConcurrentHashMap
import java.text.SimpleDateFormat
import java.util.Locale

const val SESSION_COOKIE_NAME = "__Host-ft_session"
internal const val PLAYBACK_VERIFICATION_HEADER = "X-FlareTune-Android-Verify-Playback"
internal const val D1_READ_QUOTA_EXCEEDED = "D1_READ_QUOTA_EXCEEDED"

class SessionCookieJar(private val address: InstanceAddress, saved: String? = null) : CookieJar {
    @Volatile var active: Boolean = true
        private set
    private val savedCredential = saved?.let { Cookie.parse(address.url, it) }?.takeIf(::wellFormed)
    private var cookie: Cookie? = savedCredential?.takeIf(::valid)
    private fun wellFormed(value: Cookie) = value.name == SESSION_COOKIE_NAME && value.secure && value.httpOnly &&
        value.hostOnly && value.domain == address.url.host && value.path == "/" &&
        value.value.isNotEmpty() && value.value.all { it.code in 0x21..0x7E && it !in "\" ,;\\" }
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
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val jar = SessionCookieJar(address, savedCookie)
    val isActive get() = jar.active
    @Volatile private var expectedAccount: String? = null

    internal fun bindAccount(accountId: String) { expectedAccount = accountId }

    internal fun quotaRetryAfterMs(now: Long = nowMs()): Long? {
        val until = quotaDeadlines[address.origin] ?: return null
        return (until - now).takeIf { it > 0 } ?: run {
            quotaDeadlines.remove(address.origin, until)
            null
        }
    }

    internal fun rateLimitRetryAfterMs(now: Long = nowMs()): Long? {
        val until = rateLimitDeadlines[address.origin] ?: return null
        return (until - now).takeIf { it > 0 } ?: run {
            rateLimitDeadlines.remove(address.origin, until)
            null
        }
    }

    internal fun activeBackoffMs(now: Long = nowMs()): Long? =
        listOfNotNull(quotaRetryAfterMs(now), rateLimitRetryAfterMs(now)).maxOrNull()

    private val common = baseClient.newBuilder()
        .dispatcher(Dispatcher()).connectionPool(ConnectionPool())
        .cookieJar(jar).connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (!isActive) throw ApiFailure(Failure.RETIRED)
            val request = chain.request()
            if (!request.url.isHttps) throw IOException("HTTPS required")
            if (address.sameOrigin(request.url)) {
                quotaRetryAfterMs()?.let {
                    throw ApiFailure(Failure.RATE_LIMITED, 503, D1_READ_QUOTA_EXCEEDED, retryAfterMs = it)
                }
                rateLimitRetryAfterMs()?.let {
                    throw ApiFailure(Failure.RATE_LIMITED, 429, "RATE_LIMITED", retryAfterMs = it)
                }
            }
            val response = chain.proceed(request)
            val sameOrigin = address.sameOrigin(response.request.url)
            if (sameOrigin && response.code == 503 && responseErrorCode(response) == D1_READ_QUOTA_EXCEEDED) {
                val now = nowMs()
                val until = now + quotaRetryDelayMs(response.header("Retry-After"), now)
                synchronized(quotaDeadlines) {
                    quotaDeadlines[address.origin] = maxOf(quotaDeadlines[address.origin] ?: 0, until)
                }
            } else if (sameOrigin && response.code == 429) {
                val retryAfter = response.header("Retry-After")
                if (!retryAfter.isNullOrBlank()) {
                    val now = nowMs()
                    val until = now + quotaRetryDelayMs(retryAfter, now)
                    synchronized(rateLimitDeadlines) {
                        rateLimitDeadlines[address.origin] = maxOf(rateLimitDeadlines[address.origin] ?: 0, until)
                    }
                }
            }
            val markedMediaConflict = response.request.url.encodedPath.startsWith("/media/") &&
                (expectedAccount != null || request.header("X-FlareTune-Expected-Account") != null) &&
                response.header("X-FlareTune-Session-State") in setOf("account_changed", "ACCOUNT_MISMATCH")
            val mismatchCode = if (sameOrigin && response.code == 409 && !markedMediaConflict) accountMismatchCode(response) else null
            val identityChanged = sameOrigin && response.code == 409 &&
                (markedMediaConflict || mismatchCode != null)
            val rejectedPassword = sameOrigin && response.code == 401 &&
                response.request.url.encodedPath == "/api/auth/change-password" &&
                responseErrorCode(response) == "CURRENT_PASSWORD_INCORRECT"
            val untrustedApiChallenge = sameOrigin && response.code == 401 &&
                request.tag(JsonApiRequest::class.java) != null && isHtmlChallengeResponse(response)
            val invalidSession = sameOrigin && !rejectedPassword && !untrustedApiChallenge &&
                response.request.url.encodedPath !in setOf("/api/auth/login", "/api/auth/google/exchange", "/api/auth/google/status") &&
                (response.code == 401 || identityChanged)
            if (invalidSession) {
                // Finish a verified API mismatch or 401 before cancellation can replace it with a transport error.
                val isJsonApi = request.tag(JsonApiRequest::class.java) != null
                val apiFailure = when {
                    !isJsonApi -> null
                    mismatchCode != null -> ApiFailure(Failure.SESSION_EXPIRED, response.code, mismatchCode)
                    response.code == 401 -> ApiFailure(Failure.SESSION_EXPIRED, response.code, responseErrorCode(response))
                    else -> null
                }
                if (apiFailure != null) response.close()
                if (identityChanged) retire()
                onInvalidated(this)
                if (apiFailure != null) throw apiFailure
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
            val request = chain.request()
            val builder = request.newBuilder().tag(PlaybackRequest::class.java, PlaybackRequest)
            // Wikimedia and other external image CDNs reject requests without a compliant User-Agent (403).
            if (!address.sameOrigin(request.url) && request.header("User-Agent") == null) {
                builder.header("User-Agent", EXTERNAL_MEDIA_USER_AGENT)
            }
            chain.proceed(builder.build())
        })
    }.followRedirects(true).followSslRedirects(false).build()
    fun retire() {
        jar.retire()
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

    companion object {
        private const val EXTERNAL_MEDIA_USER_AGENT = "FlareTune/1.1 (+https://github.com/arctan303/FlareTune)"
        private val quotaDeadlines = ConcurrentHashMap<String, Long>()
        private val rateLimitDeadlines = ConcurrentHashMap<String, Long>()

        internal fun clearBackoffForOrigin(origin: String) {
            quotaDeadlines.remove(origin)
            rateLimitDeadlines.remove(origin)
        }
    }
}

private object PlaybackRequest
internal object JsonApiRequest

internal fun isHtmlChallengeBody(contentType: String?, rawBody: String): Boolean {
    if (contentType?.contains("text/html", ignoreCase = true) == true) return true
    val trimmed = rawBody.trimStart()
    return trimmed.startsWith("<")
}

private fun isHtmlChallengeResponse(response: okhttp3.Response): Boolean = try {
    isHtmlChallengeBody(response.header("Content-Type"), response.peekBody(4096).string())
} catch (_: Exception) {
    false
}

private fun responseErrorCode(response: okhttp3.Response): String? = try {
    val json = JSONObject(response.peekBody(4096).string())
    (json.opt("error") as? String) ?: (json.opt("code") as? String)
} catch (_: Exception) {
    null
}

internal fun quotaRetryDelayMs(header: String?, now: Long): Long {
    val maximum = 24 * 60 * 60_000L
    val seconds = header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    if (seconds != null) return (seconds.coerceAtMost(maximum / 1_000) * 1_000).coerceAtLeast(1_000)
    val date = header?.takeIf { it.length <= 40 }?.let {
        try {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { isLenient = false }.parse(it)
        } catch (_: java.text.ParseException) { null }
    }
    return date?.let { (it.time - now).coerceIn(1_000, maximum) } ?: 5 * 60_000L
}

private fun accountMismatchCode(response: okhttp3.Response): String? = try {
    val body = JSONObject(response.peekBody(4096).string())
    sequenceOf(body.opt("error"), body.opt("code"))
        .filterIsInstance<String>()
        .firstOrNull { it == "ACCOUNT_MISMATCH" || it == "account_changed" }
} catch (_: Exception) { null }
