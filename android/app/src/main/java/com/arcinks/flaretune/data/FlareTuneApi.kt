package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.*
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

// Machine-readable server details are retained without exposing arbitrary upstream messages.
enum class Failure {
    INVALID_URL, NOT_READY, NETWORK, INVALID_LOGIN, SESSION_EXPIRED, RATE_LIMITED,
    INVALID_RESPONSE, STORAGE, REQUEST, FORBIDDEN, RETIRED,
    GOOGLE_UNAVAILABLE, GOOGLE_FAILED,
}

data class InstanceStatusResult(
    val googleEnabled: Boolean = false,
    val googleNativeEnabled: Boolean = false,
)

class ApiFailure(
    val failure: Failure,
    val httpStatus: Int? = null,
    val code: String? = null,
    val reason: String? = null,
    val details: MusicFailureDetails? = null,
    val retryAfterMs: Long? = null,
) : IOException(failure.name) {
    internal val isD1QuotaExceeded: Boolean get() = httpStatus == 503 && code == D1_READ_QUOTA_EXCEEDED
}

internal fun String.validRecordingVersion(): String? = trim().takeIf {
    it.length in 1..256 && it.none { ch -> ch.code < 0x20 || ch.code == 0x7f }
}

internal fun String.isOfflineDeviceToken() = length in 24..1024 && all {
    it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' || it == '.'
}

private fun lyricTime(raw: Any?): Double? = (raw as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..86400.0 }

internal fun JSONObject.readLyricInterludes(): List<LyricInterlude> {
    val rows = optJSONArray("interludes") ?: return emptyList()
    if (rows.length() > 2000) return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val start = lyricTime(row.opt("time")) ?: return@mapNotNull null
        val end = lyricTime(row.opt("endTime")) ?: return@mapNotNull null
        if (end > start) LyricInterlude(start, end) else null
    }
}

internal data class SessionObservation(val auth: AuthSession?, val token: String?, val accountState: String?, val anonymous: Boolean = false)

private val legacyYouTubeSongId = Regex("yt:([A-Za-z0-9_-]{11})")

internal fun migratedYouTubeSongId(id: String): String? =
    legacyYouTubeSongId.matchEntire(id)?.groupValues?.get(1)?.let { "trk_youtube_$it" }

class FlareTuneApi(val network: SessionNetwork) : AccountApi {
    private val canonicalTrackId = Regex("trk_[A-Za-z0-9_-]+")
    private val playEventTrackId = Regex("[A-Za-z0-9_-]{1,256}")

    override fun storedTrackIdForResolve(id: String): String? =
        migratedYouTubeSongId(id) ?: id.takeIf(canonicalTrackId::matches)

    override fun storedTrackIdForPlayEvent(id: String): String? =
        migratedYouTubeSongId(id) ?: id.takeIf(playEventTrackId::matches)
    private val address get() = network.address
    var session: AuthSession? = null
        private set

    private fun request(
        path: String,
        body: JSONObject? = null,
        lyricOperation: String? = null,
        method: String = if (body == null) "GET" else "POST",
    ): JSONObject = request(address.endpoint(path), body, lyricOperation, method)

    private fun request(
        url: HttpUrl,
        body: JSONObject? = null,
        lyricOperation: String? = null,
        method: String = if (body == null) "GET" else "POST",
        markSameOriginAction: Boolean = false,
    ): JSONObject {
        if (!address.sameOrigin(url)) throw ApiFailure(Failure.REQUEST)
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        session?.let { builder.header("X-FlareTune-Expected-Account", it.account.id) }
        if (body != null || markSameOriginAction) {
            builder.header("Origin", address.origin).header("X-Requested-With", "FlareTune")
        }
        if (body != null) {
            session?.let { builder.header("X-CSRF-Token", it.csrfToken) }
            builder.method(method, body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        }
        return execute(builder.build(), lyricOperation)
    }

    private fun execute(request: Request, lyricOperation: String? = null): JSONObject {
        val url = request.url
        if (!address.sameOrigin(url)) throw ApiFailure(Failure.REQUEST)
        val operation = diagnosticOperation(url.pathSegments)
        val started = System.nanoTime()
        var status: Int? = null
        fun finish(result: DiagnosticResult) {
            DiagnosticEvents.record(operation, result, status, (System.nanoTime() - started) / 1_000_000)
        }
        try {
            val tagged = request.newBuilder().tag(JsonApiRequest::class.java, JsonApiRequest).build()
            network.apiClient.newCall(tagged).execute().use { response ->
                status = response.code
                if (!response.isSuccessful) {
                    // Error text is untrusted. Only bounded identifiers and typed current-state facts cross this boundary.
                    val source = response.body?.source()
                    source?.request(64L * 1024 + 1)
                    val error = if (source != null && source.buffer.size <= 64L * 1024) {
                        try { JSONObject(source.buffer.readUtf8()) } catch (_: Exception) { null }
                    } else null
                    val code = machineField(error, "error") ?: machineField(error, "code")
                    val detailsObj = error?.optJSONObject("details")
                    val instanceState = if (url.encodedPath == "/api/instance/status") {
                        machineField(error, "state") ?: machineField(detailsObj, "state")
                    } else null
                    val reason = machineField(error, "reason") ?: machineField(detailsObj, "reason")
                    val accountChanged = response.code == 409 && code in setOf("ACCOUNT_MISMATCH", "account_changed")
                    if (accountChanged && request.header("X-FlareTune-Offline-Device") == null) network.retire()
                    val failure = when {
                        accountChanged -> Failure.SESSION_EXPIRED
                        url.encodedPath == "/api/auth/google/exchange" &&
                            code in setOf("GOOGLE_UNAVAILABLE", "google_unavailable", "google_origin_mismatch", "google_secret_unavailable") ->
                            Failure.GOOGLE_UNAVAILABLE
                        url.encodedPath == "/api/auth/google/exchange" &&
                            (response.code == 401 || code in setOf("GOOGLE_FAILED", "google_failed")) ->
                            Failure.GOOGLE_FAILED
                        url.encodedPath == "/api/auth/change-password" && code == "CURRENT_PASSWORD_INCORRECT" ->
                            Failure.REQUEST
                        response.code == 401 || code == "UNAUTHORIZED" -> when {
                            url.encodedPath == "/api/auth/login" -> Failure.INVALID_LOGIN
                            response.code == 401 && error == null -> Failure.NETWORK
                            else -> Failure.SESSION_EXPIRED
                        }
                        response.code == 403 || code == "FORBIDDEN" -> Failure.FORBIDDEN
                        response.code == 429 || code == "RATE_LIMITED" ||
                            response.code == 503 && code == D1_READ_QUOTA_EXCEEDED -> Failure.RATE_LIMITED
                        response.code == 503 && (instanceState ?: code) in setOf("setup_required", "maintenance", "recovery_required") ->
                            Failure.NOT_READY
                        else -> Failure.REQUEST
                    }
                    lyricOperation?.let { LyricsDiagnostics.http(it, response.code, code, reason) }
                    throw ApiFailure(failure, response.code, code, reason, parseFailureDetails(error), network.activeBackoffMs())
                }
                lyricOperation?.let { LyricsDiagnostics.http(it, response.code) }
                val source = response.body?.source() ?: invalidResponse()
                source.request(8L * 1024 * 1024 + 1)
                if (source.buffer.size > 8L * 1024 * 1024) invalidResponse()
                val bytes = source.buffer.readByteArray()
                val payload = try { JSONObject(bytes.toString(Charsets.UTF_8)) }
                catch (_: Exception) { invalidResponse() }
                finish(DiagnosticResult.OK)
                return payload
            }
        } catch (error: ApiFailure) {
            finish(DiagnosticEvents.failure(error))
            throw error
        } catch (error: IOException) {
            finish(if (network.isActive) DiagnosticEvents.failure(error) else DiagnosticResult.RETIRED)
            throw ApiFailure(if (network.isActive) Failure.NETWORK else Failure.RETIRED)
        }
    }

    private fun diagnosticOperation(segments: List<String>): DiagnosticOperation = when (segments.getOrNull(1)) {
        "instance" -> DiagnosticOperation.INSTANCE
        "auth" -> DiagnosticOperation.AUTH
        "tracks" -> when {
            segments.size >= 4 && segments[3] == "lyrics" ->
                if (segments.getOrNull(4) == "translate") DiagnosticOperation.LYRICS_TRANSLATION else DiagnosticOperation.LYRICS
            else -> DiagnosticOperation.SONGS
        }
        "albums" -> DiagnosticOperation.ALBUMS
        "artists", "artist-groups" -> DiagnosticOperation.ARTISTS
        "account" -> when (segments.getOrNull(2)) {
            "playlists" -> DiagnosticOperation.PLAYLISTS
            "library" -> DiagnosticOperation.PERSONAL_LIBRARY
            "play-events" -> DiagnosticOperation.PLAY_STATS
            else -> DiagnosticOperation.ACCOUNT
        }
        else -> DiagnosticOperation.OTHER_API
    }

    private fun machineField(json: JSONObject?, field: String): String? = (json?.opt(field) as? String)
        ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,100}")) }

    fun checkReady() {
        checkReadyResponse(request("/api/instance/status"))
    }

    private fun checkReadyResponse(json: JSONObject) {
        val data = envelopeData(json)
        when (data.opt("state")) {
            "ready" -> Unit
            "setup_required", "maintenance", "recovery_required" -> throw ApiFailure(Failure.NOT_READY)
            else -> invalidResponse()
        }
    }

    fun checkInstance(): InstanceStatusResult {
        checkReady()
        return InstanceStatusResult()
    }

    fun probeGoogleStatus(): InstanceStatusResult {
        return try {
            val status = envelopeData(request("/api/auth/google/status?client=${GoogleAuthPkce.nativeClient}"))
            val enabled = status.optBoolean("enabled", false)
            val nativeEnabled = status.optBoolean("nativeEnabled", false)
            InstanceStatusResult(googleEnabled = enabled, googleNativeEnabled = enabled && nativeEnabled)
        } catch (error: ApiFailure) {
            if (error.httpStatus in setOf(401, 404) || error.code in setOf("NOT_FOUND", "UNAUTHORIZED", "google_secret_unavailable")) {
                InstanceStatusResult()
            } else {
                throw error
            }
        }
    }

    fun login(username: String, password: String): AuthSession {
        val result = envelopeData(request("/api/auth/login", JSONObject().put("username", username.trim()).put("password", password)))
        return parseSession(result).also { session = it }
    }

    fun exchangeGoogleLogin(code: String, codeVerifier: String): AuthSession {
        val result = envelopeData(
            request(
                "/api/auth/google/exchange",
                JSONObject().put("code", code).put("codeVerifier", codeVerifier),
            ),
        )
        return parseSession(result).also { session = it }
    }

    fun restore(): AuthSession = parseSession(envelopeData(request("/api/auth/session"))).also { session = it }

    internal fun observeSession(accountId: String, proof: String?): SessionObservation {
        val request = Request.Builder().url(address.endpoint("/api/auth/session"))
            .header("Accept", "application/json").header("X-FlareTune-Expected-Account", accountId)
            .header("X-FlareTune-Offline-Device", proof ?: "1").build()
        val json = envelopeData(execute(request))
        val auth = if (json.opt("authenticated") == false) null else parseSession(json)
        val state = json.optJSONObject("offlineAccountState")
            ?.takeIf { proof != null && it.opt("accountId") == accountId }
            ?.opt("state") as? String
        val token = (json.opt("offlineDeviceToken") as? String)?.takeIf { auth?.account?.id == accountId && it.isOfflineDeviceToken() }
        return SessionObservation(auth, token, state, anonymous = auth == null)
    }

    internal fun installObservedSession(auth: AuthSession) { session = auth }

    private fun parseSession(data: JSONObject): AuthSession {
        // Missing or malformed session data cannot establish that a saved account signed out.
        val authenticated = data.opt("authenticated") as? Boolean ?: invalidResponse()
        if (!authenticated) throw ApiFailure(Failure.SESSION_EXPIRED)
        val user = data.optJSONObject("user") ?: invalidResponse()
        val id = user.optString("accountId")
        val csrf = data.optString("csrfToken")
        val username = user.optString("username")
        if (id.isBlank() || csrf.isBlank() || username.isBlank()) invalidResponse()
        val avatarSlot = if (user.has("avatar") && !user.isNull("avatar")) {
            (user.optJSONObject("avatar") ?: invalidResponse()).let(::parseImageSlot)
        } else null
        val avatarUrl = avatarSlot?.url ?: nullableString(user, "avatarUrl")?.let(address::media)
        return AuthSession(
            Account(
                id = id,
                username = username,
                displayName = user.optString("displayName").ifBlank { username },
                avatarUrl = avatarUrl,
                avatarRevision = avatarSlot?.revision ?: 0L,
                role = (user.opt("role") as? String)?.trim()?.ifBlank { null } ?: "member",
            ),
            csrf,
            data.optBoolean("mustChangePassword"),
        )
    }

    override fun updateDisplayName(displayName: String): Account {
        val trimmed = displayName.trim()
        if (trimmed.length > 80 || trimmed.any { it.code < 32 || it.code == 127 || it == '\u2028' || it == '\u2029' }) {
            throw ApiFailure(Failure.REQUEST)
        }
        val data = envelopeData(mutation(address.endpoint("/api/account/profile"), "PATCH", JSONObject().put("displayName", trimmed)))
        val user = data.optJSONObject("user") ?: data
        val id = requiredString(user, "accountId")
        val username = requiredString(user, "username")
        val returnedName = (user.opt("displayName") as? String)?.trim()?.ifBlank { username } ?: invalidResponse()
        val role = (user.opt("role") as? String)?.trim()?.ifBlank { null } ?: session?.account?.role ?: "member"
        session?.let { currentSession ->
            if (currentSession.account.id == id) {
                session = currentSession.copy(account = currentSession.account.copy(displayName = returnedName, role = role))
            }
        }
        return Account(id, username, returnedName, role = role)
    }

    override fun changePassword(current: String, replacement: String) {
        nullableEnvelopeData(request("/api/auth/change-password", JSONObject().put("currentPassword", current).put("newPassword", replacement)))
    }

    override fun canManageSiteSettings(): Boolean {
        val expectedAccount = session?.account?.id ?: return false
        val data = envelopeData(request("/api/auth/session"))
        val user = data.optJSONObject("user") ?: return false
        return data.opt("authenticated") == true && data.opt("mustChangePassword") == false &&
            user.opt("accountId") == expectedAccount && user.opt("role") == "admin"
    }

    override fun readSiteSettings(): SiteSettingsStatus {
        val settings = envelopeData(request("/api/admin/settings")).optJSONObject("settings") ?: invalidResponse()
        val youtube = envelopeData(request("/api/admin/extensions/youtube"))
        val lyrics = envelopeData(request("/api/admin/lyrics/settings")).optJSONObject("value") ?: invalidResponse()
        return SiteSettingsStatus(
            name = settings.optJSONObject("instance.name")?.let { nullableString(it, "value") },
            youtubeEnabled = requiredSettingsBoolean(youtube, "enabled"),
            youtubeConnected = requiredSettingsBoolean(youtube, "connected"),
            youtubeNeedsReconnect = youtube.opt("authExpired") == true || youtube.opt("needsReconnect") == true,
            onlineLyricsEnabled = requiredSettingsBoolean(lyrics, "onlineEnabled"),
            automaticTranslationEnabled = requiredSettingsBoolean(lyrics, "completionEnabled") &&
                requiredSettingsBoolean(lyrics, "automaticCompletionEnabled"),
        )
    }

    private fun requiredSettingsBoolean(json: JSONObject, key: String): Boolean =
        json.opt(key) as? Boolean ?: invalidResponse()

    override fun logout() {
        nullableEnvelopeData(request("/api/auth/logout", JSONObject()))
    }

    override fun syncState(): AccountSyncState? {
        val data = try {
            envelopeData(request("/api/account/sync-state"))
        } catch (error: ApiFailure) {
            if (error.httpStatus == 404) return null
            throw error
        }
        val checkpoint = data.optJSONObject("playbackCheckpoint")?.let(::parsePlaybackCheckpointSummary)
        return AccountSyncState(
            catalogRevision = nonNegativeLong(data, "catalogRevision"),
            libraryRevision = nonNegativeLong(data, "libraryRevision"),
            playbackCheckpoint = checkpoint,
            historyRevision = data.optionalHistoryRevision(),
        )
    }

    override fun getListeningPreferences(): ListeningPreferences? = try {
        val data = envelopeData(request("/api/account/listening-preferences"))
        readListeningPreferences(data.optJSONObject("preferences") ?: invalidResponse())
    } catch (error: ApiFailure) {
        if (error.httpStatus == 404) null else throw error
    }

    override fun saveListeningPreference(change: ListeningPreferenceChange): Boolean {
        val (field, value) = when (change) {
            is ListeningPreferenceChange.SongClick -> "songClickAction" to change.value.wireValue
            is ListeningPreferenceChange.LyricInterludes -> "showLyricInterludes" to change.value
        }
        return try {
            val body = JSONObject().put(field, value)
            val data = envelopeData(mutation(address.endpoint("/api/account/listening-preferences"), "PATCH", body))
            if (data.opt(field) != value) invalidResponse()
            true
        } catch (error: ApiFailure) {
            if (error.httpStatus == 404) false else throw error
        }
    }

    override fun getPlaybackCheckpoint(): PlaybackCheckpointDetail? {
        val data = try {
            envelopeData(request("/api/account/playback-checkpoint"))
        } catch (error: ApiFailure) {
            if (error.httpStatus == 404) return null
            throw error
        }
        val row = data.optJSONObject("checkpoint") ?: return null
        val summary = parsePlaybackCheckpointSummary(row) ?: invalidResponse()
        val queueIdsArray = row.optJSONArray("queueTrackIds")
        val queueTrackIds = if (queueIdsArray != null) {
            (0 until queueIdsArray.length().coerceAtMost(MAX_CHECKPOINT_QUEUE_TRACKS)).mapNotNull { index ->
                (queueIdsArray.opt(index) as? String)?.let(::validCheckpointTrackId)
            }.distinct()
        } else emptyList()
        val queueIndex = nonNegativeInt(row, "queueIndex", 0)
        val track = row.optJSONObject("track")?.let(::parseTrackMetadata)
        val queueTracks = row.optJSONArray("queueTracks")?.let(::parseTracks).orEmpty()
        val unavailableArray = row.optJSONArray("unavailableTrackIds")
        val unavailableTrackIds = if (unavailableArray != null) {
            (0 until unavailableArray.length().coerceAtMost(MAX_CHECKPOINT_QUEUE_TRACKS + 1)).mapNotNull { index ->
                (unavailableArray.opt(index) as? String)?.let(::validCheckpointTrackId)
            }.distinct()
        } else emptyList()
        return PlaybackCheckpointDetail(
            summary = summary,
            queueTrackIds = queueTrackIds,
            queueIndex = queueIndex,
            track = track,
            queueTracks = queueTracks,
            unavailableTrackIds = unavailableTrackIds,
        )
    }

    override fun savePlaybackCheckpoint(payload: PlaybackCheckpointPayload): PlaybackCheckpointSummary {
        val trackId = validCheckpointTrackId(payload.trackId) ?: throw ApiFailure(Failure.REQUEST)
        val clampedPosition = payload.positionSec.takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(86_400.0) ?: 0.0
        val cleanQueue = payload.queueTrackIds.asSequence()
            .mapNotNull(::validCheckpointTrackId)
            .distinct()
            .take(MAX_CHECKPOINT_QUEUE_TRACKS)
            .toList()
        val queueIds = cleanQueue.ifEmpty { listOf(trackId) }
        val queueIndex = queueIds.indexOf(trackId).takeIf { it >= 0 } ?: payload.queueIndex.coerceIn(0, queueIds.lastIndex)
        val body = JSONObject()
            .put("trackId", trackId)
            .put("positionSec", clampedPosition)
            .put("queueTrackIds", JSONArray(queueIds))
            .put("queueIndex", queueIndex)
            .put("deviceId", sanitizeCheckpointDeviceText(payload.deviceId, 128))
            .put("deviceLabel", sanitizeCheckpointDeviceText(payload.deviceLabel, 120))
        val data = envelopeData(mutation(address.endpoint("/api/account/playback-checkpoint"), "PUT", body, maxBodyBytes = 24 * 1024))
        val row = data.optJSONObject("checkpoint") ?: invalidResponse()
        return parsePlaybackCheckpointSummary(row) ?: invalidResponse()
    }

    override fun clearPlaybackCheckpoint() {
        envelopeData(mutation(address.endpoint("/api/account/playback-checkpoint"), "DELETE", JSONObject(), maxBodyBytes = 4 * 1024))
    }

    private fun parsePlaybackCheckpointSummary(row: JSONObject): PlaybackCheckpointSummary? {
        val trackId = (row.opt("trackId") as? String)?.let(::validCheckpointTrackId) ?: return null
        val revision = nonNegativeLong(row, "revision", 0L).takeIf { it > 0L } ?: return null
        val updatedAt = nonNegativeLong(row, "updatedAt", 0L)
        val positionSec = (row.opt("positionSec") as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.coerceAtMost(86_400.0) ?: 0.0
        val deviceId = sanitizeCheckpointDeviceText((row.opt("deviceId") as? String).orEmpty(), 128)
        val deviceLabel = sanitizeCheckpointDeviceText((row.opt("deviceLabel") as? String).orEmpty(), 120)
        return PlaybackCheckpointSummary(
            revision = revision,
            updatedAt = updatedAt,
            trackId = trackId,
            positionSec = positionSec,
            deviceId = deviceId,
            deviceLabel = deviceLabel,
        )
    }

    override fun recentLibrarySongs(): SongPage {
        val data = envelopeData(request("/api/tracks?sort=recently_added&limit=16"))
        val tracks = parseTracks(data.optJSONArray("tracks") ?: invalidResponse())
        val cursor = nullableString(data, "nextCursor")
        val warnings = parseSourceWarnings(data.optJSONArray("sourceWarnings"))
        return SongPage(tracks, tracks.size, cursor != null,
            partialSources = warnings.isNotEmpty(), nextCursor = cursor, sourceWarnings = warnings)
    }

    override fun songs(query: String, offset: Int): SongPage = songs(query, offset, "all")

    override fun songs(query: String, offset: Int, language: String): SongPage = songs(query, offset, language, "desc")

    override fun songs(query: String, offset: Int, language: String, sort: String): SongPage =
        songs(query, offset, language, sort, cursor = null, source = null)

    override fun songs(query: String, offset: Int, language: String, sort: String, cursor: String?, source: String?): SongPage {
        if (sort !in setOf("asc", "desc")) throw ApiFailure(Failure.REQUEST)
        if (offset !in 0..2000) throw ApiFailure(Failure.REQUEST)
        val filter = languageFilter(language, allowUntagged = true)
        val searching = query.isNotBlank()
        val builder = if (!searching) {
            if (cursor == null && offset % 50 != 0) throw ApiFailure(Failure.REQUEST)
            address.endpoint("/api/tracks").newBuilder()
                .addQueryParameter("limit", "50")
                .addQueryParameter("sort", sort)
                .apply {
                    filter?.let { addQueryParameter("language", it) }
                    cursor?.let { addQueryParameter("cursor", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }
        } else {
            address.endpoint("/api/tracks/search").newBuilder()
                .addQueryParameter("q", query.trim().take(200))
                .addQueryParameter("type", "tracks")
                .addQueryParameter("limit", "50")
                .apply {
                    cursor?.let { addQueryParameter("cursor", it) }
                    filter?.let { addQueryParameter("language", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }
        }
        val data = envelopeData(request(builder.build()))
        val array = data.optJSONArray("tracks") ?: invalidResponse()
        val nextCursor = nullableString(data, "nextCursor")
        val serverHasMore = nextCursor != null
        val next = if (data.has("nextOffset") && !data.isNull("nextOffset")) {
            nonNegativeInt(data, "nextOffset", offset + 50)
        } else offset + 50
        if (serverHasMore && next <= offset) invalidResponse()
        if (searching && data.has("nextOffset") && data.isNull("nextOffset") && nextCursor == null && serverHasMore) {
            invalidResponse()
        }
        val capped = data.opt("capped") as? Boolean ?: false
        val hasMore = serverHasMore && next <= 2000 && !capped
        val sourceWarnings = data.optJSONArray("sourceWarnings")
        val parsedWarnings = parseSourceWarnings(sourceWarnings)
        val warningCount = sourceWarnings?.length() ?: 0
        val retryContinuation = searching && hasMore && (0 until warningCount).any { index ->
            val warning = sourceWarnings?.optJSONObject(index) ?: return@any false
            warning.optBoolean("retryContinuation", false) ||
                warning.opt("code") == "CONTINUATION_PARTIAL" ||
                (warning.opt("reason") as? String)?.contains("CONTINUATION_PARTIAL") == true
        }
        return SongPage(
            songs = parseTracks(array),
            nextOffset = next,
            hasMore = hasMore,
            partialSources = warningCount > 0,
            capped = capped || (serverHasMore && next > 2000),
            retryContinuation = retryContinuation,
            nextCursor = nextCursor,
            sourceWarnings = parsedWarnings,
        )
    }

    override fun favorites(): List<Song> {
        val favorite = playlists().singleOrNull { it.kind == "favorite" } ?: return emptyList()
        return playlist(favorite.id).entries.map { it.song }
    }

    override fun albums(offset: Int): AlbumPage = albums(offset, "all")

    override fun albums(offset: Int, language: String): AlbumPage = albums(offset, language, null)

    override fun albums(offset: Int, language: String, cursor: String?): AlbumPage =
        albums(offset, language, cursor, source = null)

    override fun albums(offset: Int, language: String, cursor: String?, source: String?): AlbumPage {
        if (offset !in 0..2000) throw ApiFailure(Failure.REQUEST)
        val filter = languageFilter(language)
        val url = address.endpoint("/api/albums").newBuilder().addQueryParameter("limit", "20")
            .apply {
                cursor?.let { addQueryParameter("cursor", it) }
                filter?.let { addQueryParameter("language", it) }
                source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
            }.build()
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("albums") ?: invalidResponse()
        val albums = (0 until rows.length()).map { parseAlbum(rows.optJSONObject(it) ?: invalidResponse()) }.distinctBy { it.id }
        val next = offset + 20
        val nextCursor = nullableString(data, "nextCursor")
        val serverHasMore = nextCursor != null
        val warnings = parseSourceWarnings(data.optJSONArray("sourceWarnings"))
        return AlbumPage(albums, next, serverHasMore && next <= 2000, serverHasMore && next > 2000, nextCursor, warnings)
    }

    override fun album(id: String): AlbumDetail {
        checkId(id, 3200)
        val data = envelopeData(request(address.endpoint("/api/albums").newBuilder().addPathSegment(id).build()))
        val album = parseAlbum(data)
        if (album.id != id) invalidResponse()
        val songs = parseTracks(data.optJSONArray("tracks") ?: invalidResponse())
            .map { it.copy(albumId = album.id, album = it.album.ifBlank { album.title }, coverUrl = it.coverUrl ?: album.coverUrl) }
        return AlbumDetail(album, songs)
    }

    override fun playlists(): List<PlaylistSummary> {
        val data = completeLibraryPayload(envelopeData(request("/api/account/playlists")))
        val array = data.optJSONArray("playlists") ?: invalidResponse()
        return (0 until array.length()).map { parsePlaylist(array.optJSONObject(it) ?: invalidResponse()) }
    }

    override fun playlist(id: String): PlaylistDetail {
        checkId(id, 240)
        val data = completeLibraryPayload(envelopeData(request(playlistUrl(id)))).let {
            it.optJSONObject("playlist") ?: it
        }
        return parsePlaylistDetail(data).also { if (it.playlist.id != id) invalidResponse() }
    }

    override fun createPlaylist(name: String, description: String, songIds: List<String>, idempotencyKey: String?): PlaylistMutationResult {
        val body = JSONObject().put("name", playlistName(name)).put("description", playlistDescription(description))
            .put("trackIds", JSONArray(validSongIds(songIds, 0, 500)))
        if (!idempotencyKey.isNullOrEmpty()) body.put("idempotencyKey", idempotencyKey)
        return parsePlaylistMutation(envelopeData(mutation(address.endpoint("/api/account/playlists"), "POST", body)))
    }

    override fun updatePlaylist(id: String, expectedRevision: Long, name: String?, description: String?): PlaylistMutationResult {
        if (name == null && description == null) throw ApiFailure(Failure.REQUEST)
        val body = revisionBody(expectedRevision)
        name?.let { body.put("name", playlistName(it)) }
        description?.let { body.put("description", playlistDescription(it)) }
        return parsePlaylistMutation(envelopeData(mutation(playlistUrl(id), "PATCH", body)), id)
    }

    override fun deletePlaylist(id: String, expectedRevision: Long): PlaylistDeleteResult {
        val data = envelopeData(mutation(playlistUrl(id), "DELETE", revisionBody(expectedRevision)))
        val outcome = nullableString(data, "outcome") ?: "applied"
        if (outcome != "applied") invalidResponse()
        val deletedId = nullableString(data, "deletedPlaylistId") ?: id
        if (deletedId != id) invalidResponse()
        val shelf = data.optJSONObject("shelf")?.let(::parseShelf)
            ?: PlaylistShelf(0L, 0L, emptyList())
        return PlaylistDeleteResult("applied", id, shelf)
    }

    override fun replacePlaylistSongs(id: String, songIds: List<String>, expectedRevision: Long, name: String?, description: String?): PlaylistMutationResult {
        val body = revisionBody(expectedRevision).put("trackIds", JSONArray(validSongIds(songIds, 0, 500)))
        name?.let { body.put("name", playlistName(it)) }
        description?.let { body.put("description", playlistDescription(it)) }
        return parsePlaylistMutation(envelopeData(mutation(playlistUrl(id, "items"), "PUT", body)), id, requireDetail = true)
    }

    override fun removePlaylistSong(id: String, songId: String, expectedRevision: Long): PlaylistMutationResult =
        removePlaylistSongs(id, listOf(songId), expectedRevision)

    override fun removePlaylistSongs(id: String, songIds: List<String>, expectedRevision: Long): PlaylistMutationResult {
        val body = revisionBody(expectedRevision).put("trackIds", JSONArray(validSongIds(songIds, 1, 500)))
        return parsePlaylistMutation(envelopeData(mutation(playlistUrl(id, "items"), "DELETE", body)), id, requireDetail = true)
    }

    override fun addPlaylistSongs(targets: List<PlaylistTarget>, songIds: List<String>): PlaylistAddResult {
        if (targets.size !in 1..50 || targets.map { it.playlistId }.distinct().size != targets.size) throw ApiFailure(Failure.REQUEST)
        val ids = validSongIds(songIds, 1, 100)
        if (targets.size * ids.size > 500) throw ApiFailure(Failure.REQUEST)
        targets.forEach { checkId(it.playlistId, 240); revisionBody(it.expectedRevision) }
        val results = targets.map { target ->
            try {
                val data = envelopeData(
                    mutation(
                        playlistUrl(target.playlistId, "items"),
                        "POST",
                        revisionBody(target.expectedRevision).put("trackIds", JSONArray(ids)),
                    ),
                )
                val outcome = nullableString(data, "outcome") ?: "applied"
                if (outcome !in setOf("applied", "noop", "failed")) invalidResponse()
                val added = (data.optJSONArray("addedTrackIds") ?: data.optJSONArray("addedSongIds"))?.let(::stringIds)
                    ?: if (outcome == "applied") ids else emptyList()
                val noop = (data.optJSONArray("noopTrackIds") ?: data.optJSONArray("noopSongIds"))?.let(::stringIds)
                    ?: if (outcome == "noop") ids else emptyList()
                if ((added + noop).any { it !in ids } || added.any { it in noop }) invalidResponse()
                val revision = data.optJSONObject("playlist")?.let { nonNegativeLong(it, "revision") }
                    ?: if (data.has("revision")) nonNegativeLong(data, "revision") else null
                PlaylistTargetResult(target.playlistId, outcome, added, noop, revision, machineField(data, "error"))
            } catch (error: ApiFailure) {
                if (error.failure in setOf(Failure.NETWORK, Failure.RETIRED, Failure.SESSION_EXPIRED, Failure.NOT_READY)) throw error
                PlaylistTargetResult(target.playlistId, "failed", emptyList(), emptyList(), error.details?.playlist?.revision, error.code ?: error.failure.name)
            }
        }
        val affected = results.filter { it.outcome == "applied" }.map { it.playlistId }
        val overall = when {
            results.any { it.outcome == "failed" } -> if (affected.isEmpty()) "failed" else "partial"
            affected.isEmpty() -> "noop"
            else -> "applied"
        }
        return PlaylistAddResult(overall, results, affected)
    }

    override fun playlistShelf(): PlaylistShelf {
        val library = parsePersonalLibrary(envelopeData(request("/api/account/library")))
        return PlaylistShelf(
            revision = library.revision,
            items = library.items.filter { it.ref.kind == LibraryItemKind.PLAYLIST }.map { ShelfItem(it.ref.id) },
        )
    }

    override fun updatePlaylistShelf(items: List<ShelfItem>, expectedRevision: Long): ShelfMutationResult {
        if (items.size !in 1..51 || items.map { it.id }.distinct().size != items.size || items.any { it.kind != "member" }) {
            throw ApiFailure(Failure.REQUEST)
        }
        val library = parsePersonalLibrary(envelopeData(request("/api/account/library")))
        val nonPlaylists = library.items.filter { it.ref.kind != LibraryItemKind.PLAYLIST }.map { it.ref }
        val playlistRefs = items.map { LibraryItemRef(LibraryItemKind.PLAYLIST, it.id.also { id -> checkId(id, 240) }) }
        val updated = updatePersonalLibraryOrder(playlistRefs + nonPlaylists, expectedRevision)
        val resultingShelf = PlaylistShelf(
            updated.revision,
            items = updated.items.filter { it.ref.kind == LibraryItemKind.PLAYLIST }.map { ShelfItem(it.ref.id) },
        )
        return ShelfMutationResult("applied", resultingShelf)
    }

    override fun personalLibrary(): PersonalLibrary? = try {
        parsePersonalLibrary(envelopeData(request("/api/account/library")))
    } catch (error: ApiFailure) {
        if (error.httpStatus in setOf(404, 405) || error.code == "NOT_FOUND") null
        else throw error
    }

    override fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean): PersonalLibrary {
        if (ref.kind == LibraryItemKind.PLAYLIST || !validLibraryRef(ref)) throw ApiFailure(Failure.REQUEST)
        val body = JSONObject()
            .put("action", if (saved) "add" else "remove")
            .put("item", libraryRefBody(ref))
        val result = parsePersonalLibrary(envelopeData(mutation(address.endpoint("/api/account/library"), "PUT", body)))
        if (result.hasItem(ref) != saved) invalidResponse()
        return result
    }

    override fun updatePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long): PersonalLibrary {
        if (items.size > 151 || items.map { it.key }.toSet().size != items.size || items.any { !validLibraryRef(it) }) {
            throw ApiFailure(Failure.REQUEST)
        }
        val body = revisionBody(expectedRevision).put("items", JSONArray(items.map(::libraryRefBody)))
        val result = parsePersonalLibrary(
            envelopeData(
                mutation(
                    address.endpoint("/api/account/library"),
                    "PUT",
                    body,
                    maxBodyBytes = 512 * 1024,
                ),
            ),
        )
        if (result.items.map { it.ref.key } != items.map { it.key }) invalidResponse()
        return result
    }

    private fun libraryRefBody(ref: LibraryItemRef) = JSONObject()
        .put("kind", ref.kind.wire)
        .put("id", ref.id)
        .apply { ref.source?.let { put("source", it) } }

    private fun validLibraryRef(ref: LibraryItemRef): Boolean =
        ref.id.isNotBlank() && ref.id.length <= 3200 && ref.id == ref.id.trim() &&
            ref.id !in setOf(".", "..") && ref.id.none { it.code < 32 || it.code == 127 }

    private fun parsePersonalLibrary(data: JSONObject): PersonalLibrary {
        completeLibraryPayload(data)
        val rows = data.optJSONArray("items") ?: invalidResponse()
        if (rows.length() > 151) invalidResponse()
        val items = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            val kind = LibraryItemKind.entries.firstOrNull { it.wire == row.opt("kind") } ?: invalidResponse()
            val source = nullableString(row, "source")
            val ref = LibraryItemRef(kind, requiredString(row, "id"), source)
            if (!validLibraryRef(ref)) invalidResponse()
            LibraryItem(
                ref,
                nullableString(row, "title"),
                nullableString(row, "subtitle"),
                nullableString(row, "coverUrl")?.let(address::media),
                if (row.isNull("addedAt") || !row.has("addedAt")) null else nonNegativeLong(row, "addedAt"),
            )
        }
        if (items.map { it.ref.key }.toSet().size != items.size) invalidResponse()
        return PersonalLibrary(nonNegativeLong(data, "revision"), items)
    }

    override fun favoriteMembership(songIds: List<String>): FavoriteMembership {
        val favorite = playlists().singleOrNull { it.kind == "favorite" } ?: invalidResponse()
        val detail = playlist(favorite.id)
        if (detail.playlist.kind != "favorite") invalidResponse()
        val requested = songIds.toSet()
        return FavoriteMembership(detail.playlist, detail.entries.map { it.song.id }.filter { it in requested }.toSet())
    }

    private fun playlistUrl(id: String, vararg segments: String): HttpUrl {
        checkId(id, 240)
        return address.endpoint("/api/account/playlists").newBuilder().addPathSegment(id).apply {
            segments.forEach { addPathSegment(it) }
        }.build()
    }

    private fun mutation(url: HttpUrl, method: String, body: JSONObject, maxBodyBytes: Int = 64 * 1024): JSONObject {
        requireMutationSession()
        if (body.toString().toByteArray(Charsets.UTF_8).size > maxBodyBytes) throw ApiFailure(Failure.REQUEST)
        return request(url, body, method = method)
    }

    private fun requireMutationSession() {
        if (!network.isActive) throw ApiFailure(Failure.RETIRED)
        val auth = session ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        if (auth.mustChangePassword) throw ApiFailure(Failure.FORBIDDEN)
    }

    private fun revisionBody(revision: Long): JSONObject {
        if (revision !in 0..9_007_199_254_740_991L) throw ApiFailure(Failure.REQUEST)
        return JSONObject().put("expectedRevision", revision)
    }

    private fun playlistName(value: String): String = value.trim().also {
        if (it.codePointCount(0, it.length) !in 1..40) throw ApiFailure(Failure.REQUEST)
    }

    private fun playlistDescription(value: String): String = value.trim().also {
        if (it.codePointCount(0, it.length) > 300) throw ApiFailure(Failure.REQUEST)
    }

    private fun validSongIds(ids: List<String>, minimum: Int, maximum: Int): List<String> {
        if (ids.size !in minimum..maximum || ids.distinct().size != ids.size) throw ApiFailure(Failure.REQUEST)
        ids.forEach { checkId(it, 256) }
        return ids
    }

    private fun mutationOutcome(data: JSONObject): String = (nullableString(data, "outcome") ?: "applied").also {
        if (it !in setOf("applied", "noop")) invalidResponse()
    }

    private fun parsePlaylistMutation(data: JSONObject, expectedId: String? = null, requireDetail: Boolean = false): PlaylistMutationResult {
        val outcome = mutationOutcome(data)
        val raw = data.optJSONObject("playlist") ?: invalidResponse()
        val summary = parsePlaylist(raw)
        if (expectedId != null && summary.id != expectedId) invalidResponse()
        val detail = if (raw.has("tracks")) parsePlaylistDetail(raw) else null
        if (requireDetail && detail == null) invalidResponse()
        val shelf = if (data.has("shelf") && !data.isNull("shelf")) parseShelf(data.optJSONObject("shelf") ?: invalidResponse()) else null
        return PlaylistMutationResult(summary, detail, shelf, outcome)
    }

    private fun parsePlaylistDetail(data: JSONObject): PlaylistDetail {
        completeLibraryPayload(data)
        val summary = parsePlaylist(data)
        val rows = data.optJSONArray("tracks") ?: invalidResponse()
        if (data.has("songCount") && summary.songCount != rows.length()) invalidResponse()
        val entries = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            PlaylistSong(parseTrackMetadata(row), nonNegativeInt(row, "sortOrder", index), nonNegativeLong(row, "addedAt", 0))
        }
        if (entries.map { it.song.id }.distinct().size != entries.size) invalidResponse()
        return PlaylistDetail(summary, entries.sortedBy { it.sortOrder })
    }

    private fun parseTrackMetadata(row: JSONObject): Song {
        requiredString(row, "id")
        return parseTrack(row) ?: invalidResponse()
    }

    private fun songRelations(row: JSONObject, id: String): SongRelations = try {
        row.readSongRelations(id)
    } catch (_: IllegalArgumentException) { invalidResponse() }

    private fun parseShelf(data: JSONObject): PlaylistShelf {
        completeLibraryPayload(data)
        val rows = data.optJSONArray("items") ?: invalidResponse()
        if (rows.length() > 51) invalidResponse()
        val items = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            ShelfItem(requiredString(row, "id"), nullableString(row, "kind") ?: "member")
        }
        if (items.map { it.id }.distinct().size != items.size) invalidResponse()
        return PlaylistShelf(nonNegativeLong(data, "revision"), nonNegativeLong(data, "updatedAt", 0), items)
    }

    private fun completeLibraryPayload(data: JSONObject): JSONObject {
        if (data.optBoolean("hasMore") || data.optBoolean("partial") || data.optBoolean("partialSources")) invalidResponse()
        return data
    }

    private fun stringIds(array: JSONArray): List<String> = (0 until array.length()).map { index ->
        (array.opt(index) as? String)?.takeIf { it.isNotBlank() && !it.any { char -> char.code < 32 || char.code == 127 } } ?: invalidResponse()
    }.also { if (it.distinct().size != it.size) invalidResponse() }

    private fun parseFailureDetails(error: JSONObject?): MusicFailureDetails? {
        val data = error?.optJSONObject("details") ?: error?.optJSONObject("data") ?: return null
        // Malformed optional details never replace the original HTTP status/code.
        val playlist = try { data.optJSONObject("playlist")?.let(::parsePlaylist) } catch (_: ApiFailure) { null }
        val shelf = try { data.optJSONObject("shelf")?.let(::parseShelf) } catch (_: ApiFailure) { null }
        val missing = try {
            (data.optJSONArray("missingTrackIds") ?: data.optJSONArray("missingSongIds"))?.let(::stringIds).orEmpty()
        } catch (_: ApiFailure) { emptyList() }
        return if (playlist == null && shelf == null && missing.isEmpty()) null else MusicFailureDetails(playlist, shelf, missing)
    }

    override fun artists(query: String, offset: Int, language: String): ArtistPage = artists(query, offset, language, null)

    override fun artists(query: String, offset: Int, language: String, cursor: String?): ArtistPage =
        artists(query, offset, language, cursor, source = null)

    override fun artists(query: String, offset: Int, language: String, cursor: String?, source: String?): ArtistPage {
        checkOffset(offset)
        val filter = languageFilter(language)
        val searching = catalogName(query) != null
        val url = if (searching) {
            address.endpoint("/api/tracks/search").newBuilder()
                .addQueryParameter("q", catalogName(query)!!)
                .addQueryParameter("type", "artists")
                .addQueryParameter("limit", "20")
                .apply {
                    cursor?.let { addQueryParameter("cursor", it) }
                    filter?.let { addQueryParameter("language", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }
                .build()
        } else {
            address.endpoint("/api/artists").newBuilder()
                .addQueryParameter("limit", "20")
                .apply {
                    cursor?.let { addQueryParameter("cursor", it) }
                    filter?.let { addQueryParameter("language", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }
                .build()
        }
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("artists") ?: invalidResponse()
        val artists = (0 until rows.length()).map { parseArtist(rows.optJSONObject(it) ?: invalidResponse()) }
        val nextCursor = nullableString(data, "nextCursor")
        val more = nextCursor != null
        val warnings = parseSourceWarnings(data.optJSONArray("sourceWarnings"))
        return ArtistPage(artists, offset + 20, more && offset + 20 <= 2000, artists.size, more && offset + 20 > 2000, nextCursor, warnings)
    }

    override fun artist(name: String, offset: Int): ArtistDetail = artist(name, offset, null)

    override fun artist(id: String, offset: Int, cursor: String?): ArtistDetail = artist(id, offset, cursor, visit = false)

    override fun artist(id: String, offset: Int, cursor: String?, visit: Boolean): ArtistDetail =
        artist(id, offset, cursor, visit, source = null)

    override fun artist(id: String, offset: Int, cursor: String?, visit: Boolean, source: String?): ArtistDetail {
        checkOffset(offset)
        checkId(id, 256)
        val visitDetail = visit && offset == 0 && cursor == null
        val data = envelopeData(request(artistDetailUrl(id, 50, cursor, visitDetail, source), markSameOriginAction = visitDetail))
        val artist = parseArtist(data)
        if (artist.id != id) invalidResponse()
        val nextCursor = nullableString(data, "nextCursor")
        val more = nextCursor != null
        val albums = if (data.has("albums") && !data.isNull("albums")) {
            val rows = data.optJSONArray("albums") ?: invalidResponse()
            (0 until rows.length()).map { parseAlbum(rows.optJSONObject(it) ?: invalidResponse()) }
        } else emptyList()
        return ArtistDetail(
            artist = artist,
            songs = parseTracks(data.optJSONArray("tracks") ?: invalidResponse()),
            nextOffset = offset + 50,
            hasMore = more && offset + 50 <= 2000,
            capped = more && offset + 50 > 2000,
            albums = albums,
            nextCursor = nextCursor,
            members = parseGroupMembers(data.optJSONArray("members")),
            aliases = stringArray(data.optJSONArray("aliases")),
            sources = stringArray(data.optJSONArray("sources")),
        )
    }

    override fun sources(): List<MusicSource> {
        val data = envelopeData(request("/api/sources"))
        val rows = data.optJSONArray("sources") ?: invalidResponse()
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = nullableString(row, "id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return@mapNotNull null
            MusicSource(
                id = id,
                displayName = nullableString(row, "displayName")?.takeIf(String::isNotBlank) ?: id,
                isExternal = row.optBoolean("isExternal", false),
                status = nullableString(row, "status").orEmpty(),
                connected = row.optBoolean("connected", true),
            )
        }
    }

    override fun admitTrack(trackId: String): TrackAdmissionResult {
        checkId(trackId, 256)
        val body = JSONObject().put("trackId", trackId)
        val data = envelopeData(mutation(address.endpoint("/api/tracks/admit"), "POST", body, 8 * 1024))
        fun list(field: String): List<String> = data.optJSONArray(field)?.let { rows ->
            (0 until rows.length()).mapNotNull { (rows.opt(it) as? String)?.takeIf(String::isNotBlank) }
        }.orEmpty()
        return TrackAdmissionResult(list("trackIds"), list("admitted"), list("alreadyAdmitted"))
    }

    override fun artistGroups(): ArtistGroupList {
        val data = envelopeData(request("/api/artist-groups"))
        val rows = data.optJSONArray("groups") ?: invalidResponse()
        return ArtistGroupList(
            revision = nonNegativeLong(data, "revision"),
            groups = (0 until rows.length()).map { parseArtistGroup(rows.optJSONObject(it) ?: invalidResponse()) },
        )
    }

    override fun artistGroupCandidates(query: String): ArtistGroupCandidates {
        val clean = catalogName(query)
        val url = address.endpoint("/api/artist-groups/candidates").newBuilder().apply {
            if (clean != null) {
                addQueryParameter("q", clean)
                addQueryParameter("online", "1")
            }
        }.build()
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("candidates") ?: invalidResponse()
        if (rows.length() > 60) invalidResponse()
        return ArtistGroupCandidates(
            revision = nonNegativeLong(data, "revision"),
            candidates = (0 until rows.length()).map { index ->
                val row = rows.optJSONObject(index) ?: invalidResponse()
                val registered = row.opt("registered") as? Boolean ?: invalidResponse()
                ArtistGroupCandidate(
                    id = requiredString(row, "id"),
                    source = nullableString(row, "source"),
                    name = nullableString(row, "name").orEmpty(),
                    coverUrl = nullableString(row, "coverUrl")?.let(address::media),
                    registered = registered,
                    groupId = nullableString(row, "groupId"),
                )
            },
        )
    }

    override fun createArtistGroup(
        expectedRevision: Long,
        memberIds: List<String>,
        name: String?,
        aliases: List<String>,
    ): ArtistGroupMutation {
        val revision = revisionBody(expectedRevision)
        if (memberIds.isEmpty() || memberIds.size > 64 || memberIds.distinct().size != memberIds.size ||
            memberIds.any { !it.isRegisteredArtistId() }) throw ApiFailure(Failure.REQUEST)
        val body = revision
            .put("memberIds", JSONArray(memberIds))
            .put("aliases", aliasesJson(aliases))
        name?.let { body.put("name", groupLabel(it)) }
        val data = envelopeData(mutation(address.endpoint("/api/artist-groups"), "POST", body, 32 * 1024))
        return parseArtistGroupMutation(data, expectedId = null)
    }

    override fun updateArtistGroup(
        groupId: String,
        expectedRevision: Long,
        name: String?,
        aliases: List<String>?,
    ): ArtistGroupMutation {
        if (!isGroupArtistId(groupId)) throw ApiFailure(Failure.REQUEST)
        val body = revisionBody(expectedRevision)
        name?.let { body.put("name", groupLabel(it)) }
        aliases?.let { body.put("aliases", aliasesJson(it)) }
        val url = address.endpoint("/api/artist-groups").newBuilder().addPathSegment(groupId).build()
        val data = envelopeData(mutation(url, "PATCH", body, 32 * 1024))
        return parseArtistGroupMutation(data, expectedId = groupId)
    }

    override fun dissolveArtistGroup(groupId: String, expectedRevision: Long): ArtistGroupDissolveResult {
        if (!isGroupArtistId(groupId)) throw ApiFailure(Failure.REQUEST)
        val url = address.endpoint("/api/artist-groups").newBuilder().addPathSegment(groupId).build()
        val data = envelopeData(mutation(url, "DELETE", revisionBody(expectedRevision), 8 * 1024))
        val revision = nonNegativeLong(data, "revision")
        if (data.optBoolean("dissolved") != true || nullableString(data, "groupId") != groupId) invalidResponse()
        return ArtistGroupDissolveResult(revision, groupId)
    }

    override fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        if (!isGroupArtistId(groupId) || !artistId.isRegisteredArtistId()) throw ApiFailure(Failure.REQUEST)
        val body = revisionBody(expectedRevision).put("artistId", artistId)
        val url = address.endpoint("/api/artist-groups").newBuilder().addPathSegment(groupId)
            .addPathSegment("members").build()
        val data = envelopeData(mutation(url, "POST", body, 8 * 1024))
        return parseArtistGroupMutation(data, expectedId = groupId)
    }

    override fun removeArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        if (!isGroupArtistId(groupId) || !artistId.isRegisteredArtistId()) throw ApiFailure(Failure.REQUEST)
        val url = address.endpoint("/api/artist-groups").newBuilder().addPathSegment(groupId)
            .addPathSegment("members").addPathSegment(artistId).build()
        val data = envelopeData(mutation(url, "DELETE", revisionBody(expectedRevision), 8 * 1024))
        val revision = nonNegativeLong(data, "revision")
        val dissolved = data.opt("dissolved") as? Boolean ?: invalidResponse()
        val group = if (data.isNull("group")) null else parseArtistGroup(data.optJSONObject("group") ?: invalidResponse())
        if (group != null && group.id != groupId) invalidResponse()
        if (dissolved && group != null) invalidResponse()
        return ArtistGroupMutation(revision, group, dissolved)
    }

    private fun parseArtistGroupMutation(data: JSONObject, expectedId: String?): ArtistGroupMutation {
        val revision = nonNegativeLong(data, "revision")
        val group = data.optJSONObject("group")?.let(::parseArtistGroup) ?: invalidResponse()
        if (expectedId != null && group.id != expectedId) invalidResponse()
        return ArtistGroupMutation(revision, group)
    }

    private fun groupLabel(raw: String): String = raw.trim().also {
        if (it.isEmpty() || it.length > 256 || it.any { ch -> ch.code < 32 || ch.code == 127 }) throw ApiFailure(Failure.REQUEST)
    }

    private fun aliasesJson(aliases: List<String>): JSONArray {
        if (aliases.size > 64) throw ApiFailure(Failure.REQUEST)
        return JSONArray(aliases.map(::groupLabel))
    }

    override fun getCatalogArtist(artistId: String): CatalogArtistDetail {
        checkId(artistId, 256)
        val url = address.endpoint("/api/admin/catalog/artists").newBuilder().addPathSegment(artistId).build()
        return parseCatalogArtist(envelopeData(request(url)))
    }

    override fun updateCatalogArtistDisplayName(
        artistId: String,
        displayName: String,
        expectedUpdatedAt: String,
    ): CatalogArtistDetail {
        checkId(artistId, 256)
        val trimmed = displayName.trim()
        if (trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 } || expectedUpdatedAt.isBlank()) {
            throw ApiFailure(Failure.REQUEST)
        }
        val url = address.endpoint("/api/admin/catalog/artists").newBuilder().addPathSegment(artistId).build()
        val body = JSONObject().put("displayName", trimmed).put("expectedUpdatedAt", expectedUpdatedAt)
        return parseCatalogArtist(envelopeData(mutation(url, "PATCH", body)))
    }

    override fun getCatalogTrack(trackId: String): CatalogTrackDetail {
        checkId(trackId, 256)
        val url = address.endpoint("/api/admin/catalog/tracks").newBuilder().addPathSegment(trackId).build()
        return parseCatalogTrack(envelopeData(request(url)))
    }

    override fun updateCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
        checkId(trackId, 256)
        if (patch.expectedUpdatedAt.isBlank()) throw ApiFailure(Failure.REQUEST)
        val url = address.endpoint("/api/admin/catalog/tracks").newBuilder().addPathSegment(trackId).build()
        val body = JSONObject().put("expectedUpdatedAt", patch.expectedUpdatedAt)
        patch.title?.let { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 }) {
                throw ApiFailure(Failure.REQUEST)
            }
            body.put("title", trimmed)
        }
        if (patch.updateLanguage) {
            val lang = patch.language?.trim()?.takeIf { it.isNotEmpty() }
            body.put("language", lang ?: JSONObject.NULL)
        }
        if (patch.updateCoverRef) {
            val cover = patch.coverRef?.trim()?.takeIf { it.isNotEmpty() }
            body.put("coverRef", cover ?: JSONObject.NULL)
        }
        // Only local tracks (`trk_loc_*`) allow artist/album edits; third-party tracks strictly omit them.
        if (trackId.startsWith("trk_loc_")) {
            if (patch.artistIds != null) {
                val ids = JSONArray()
                patch.artistIds.forEach { artistId ->
                    checkId(artistId, 256)
                    ids.put(artistId)
                }
                body.put("artistIds", ids)
            } else {
                patch.artist?.let { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 }) {
                        throw ApiFailure(Failure.REQUEST)
                    }
                    body.put("artist", trimmed.ifEmpty { JSONObject.NULL })
                }
            }
            if (patch.updateAlbumId) {
                patch.albumId?.let { checkId(it, 256) }
                body.put("albumId", patch.albumId ?: JSONObject.NULL)
            } else {
                patch.album?.let { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 }) {
                        throw ApiFailure(Failure.REQUEST)
                    }
                    body.put("album", trimmed.ifEmpty { JSONObject.NULL })
                }
            }
        }
        val data = envelopeData(mutation(url, "PUT", body))
        return parseTrack(data) ?: invalidResponse()
    }

    override fun searchLocalCatalogArtists(query: String): List<CatalogEntityCandidate> {
        val url = address.endpoint("/api/admin/catalog/artists").newBuilder()
            .addQueryParameter("source", "local")
            .addQueryParameter("limit", "40")
            .addQueryParameter("offset", "0")
            .apply { catalogName(query)?.let { addQueryParameter("q", it) } }
            .build()
        val data = envelopeData(request(url))
        val items = data.optJSONArray("artists") ?: return emptyList()
        return (0 until items.length()).mapNotNull { index ->
            val row = items.optJSONObject(index) ?: return@mapNotNull null
            val source = nullableString(row, "source") ?: "local"
            if (source != "local") return@mapNotNull null
            val id = nullableString(row, "id") ?: return@mapNotNull null
            val display = nullableString(row, "displayName")?.takeIf { it.isNotBlank() }
                ?: nullableString(row, "name")?.takeIf { it.isNotBlank() }
                ?: nullableString(row, "originalName")?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            CatalogEntityCandidate(id = id, name = display, source = source)
        }
    }

    override fun searchLocalCatalogAlbums(query: String): List<CatalogEntityCandidate> {
        val url = address.endpoint("/api/admin/catalog/albums").newBuilder()
            .addQueryParameter("source", "local")
            .addQueryParameter("limit", "40")
            .addQueryParameter("offset", "0")
            .apply { catalogName(query)?.let { addQueryParameter("q", it) } }
            .build()
        val data = envelopeData(request(url))
        val items = data.optJSONArray("albums") ?: return emptyList()
        return (0 until items.length()).mapNotNull { index ->
            val row = items.optJSONObject(index) ?: return@mapNotNull null
            val source = nullableString(row, "source") ?: "local"
            if (source != "local") return@mapNotNull null
            val id = nullableString(row, "id") ?: return@mapNotNull null
            val display = nullableString(row, "displayName")?.takeIf { it.isNotBlank() }
                ?: nullableString(row, "title")?.takeIf { it.isNotBlank() }
                ?: nullableString(row, "originalName")?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val artist = nullableString(row, "artist")?.takeIf { it.isNotBlank() }
            CatalogEntityCandidate(id = id, name = display, subtitle = artist, source = source)
        }
    }

    override fun createLocalCatalogArtist(name: String): CatalogEntityCandidate {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 }) {
            throw ApiFailure(Failure.REQUEST)
        }
        val url = address.endpoint("/api/admin/catalog/artists")
        val data = envelopeData(mutation(url, "POST", JSONObject().put("name", trimmed)))
        val id = requiredString(data, "id")
        val display = nullableString(data, "displayName")?.takeIf { it.isNotBlank() }
            ?: nullableString(data, "name")?.takeIf { it.isNotBlank() }
            ?: trimmed
        return CatalogEntityCandidate(id = id, name = display, source = "local")
    }

    override fun createLocalCatalogAlbum(title: String, artistId: String?): CatalogEntityCandidate {
        val trimmed = title.trim()
        if (trimmed.isEmpty() || trimmed.length > 256 || trimmed.any { it.code < 32 || it.code == 127 }) {
            throw ApiFailure(Failure.REQUEST)
        }
        artistId?.let { checkId(it, 256) }
        val url = address.endpoint("/api/admin/catalog/albums")
        val body = JSONObject().put("title", trimmed).apply {
            if (!artistId.isNullOrBlank()) put("artistId", artistId)
        }
        val data = envelopeData(mutation(url, "POST", body))
        val id = requiredString(data, "id")
        val display = nullableString(data, "displayName")?.takeIf { it.isNotBlank() }
            ?: nullableString(data, "title")?.takeIf { it.isNotBlank() }
            ?: trimmed
        val artist = nullableString(data, "artist")?.takeIf { it.isNotBlank() }
        return CatalogEntityCandidate(id = id, name = display, subtitle = artist, source = "local")
    }

    override fun uploadCatalogCover(bytes: ByteArray, mimeType: String): String {
        requireMutationSession()
        if (bytes.isEmpty() || bytes.size > 10 * 1024 * 1024) throw ApiFailure(Failure.REQUEST)
        val (ext, contentType) = when (mimeType.trim().lowercase(java.util.Locale.ROOT)) {
            "image/jpeg", "image/jpg" -> "jpg" to "image/jpeg"
            "image/png" -> "png" to "image/png"
            "image/webp" -> "webp" to "image/webp"
            else -> throw ApiFailure(Failure.REQUEST)
        }
        val auth = session ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        val randomBytes = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }
        val hexId = randomBytes.joinToString("") { "%02x".format(it) }
        val url = address.endpoint("/api/admin/catalog/media/cover").newBuilder()
            .addPathSegment("$hexId.$ext")
            .build()
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("Origin", address.origin)
            .header("X-Requested-With", "FlareTune")
            .header("X-FlareTune-Expected-Account", auth.account.id)
            .header("X-CSRF-Token", auth.csrfToken)
            .header("X-FlareTune-Media-Size", bytes.size.toString())
            .put(bytes.copyOf().toRequestBody(contentType.toMediaType()))
        val data = envelopeData(execute(builder.build()))
        val rawPath = nullableString(data, "path")
            ?: nullableString(data, "url")?.replaceFirst(Regex("^/media/covers?/"), "cover/")
            ?: invalidResponse()
        if (!rawPath.startsWith("cover/")) invalidResponse()
        return rawPath
    }

    private fun parseCatalogArtist(data: JSONObject): CatalogArtistDetail {
        val id = requiredString(data, "id")
        val originalName = nullableString(data, "originalName") ?: nullableString(data, "name") ?: invalidResponse()
        val displayName = (data.opt("displayName") as? String)?.trim().orEmpty()
        val updatedAt = requiredString(data, "updatedAt")
        return CatalogArtistDetail(
            id = id,
            originalName = originalName,
            displayName = displayName,
            updatedAt = updatedAt,
            source = nullableString(data, "source"),
        )
    }

    private fun parseCatalogTrack(data: JSONObject): CatalogTrackDetail {
        val id = requiredString(data, "id")
        val title = (data.opt("title") as? String)?.trim().orEmpty().ifBlank { id }
        val updatedAt = requiredString(data, "updatedAt")
        val links = songRelations(data, id)
        return CatalogTrackDetail(
            id = id,
            title = title,
            artist = (data.opt("artist") as? String).orEmpty(),
            album = (data.opt("album") as? String).orEmpty(),
            language = nullableString(data, "language"),
            updatedAt = updatedAt,
            source = nullableString(data, "source"),
            cataloged = (data.opt("cataloged") as? Boolean) ?: id.startsWith("trk_loc_"),
            coverUrl = nullableString(data, "coverUrl")?.let(address::media),
            customCover = data.optBoolean("customCover", false),
            artists = links.artists,
            artistId = links.artistId,
            albumId = links.albumId,
        )
    }

    private fun parseArtistGroup(data: JSONObject): ArtistGroup {
        val id = requiredString(data, "id")
        if (!isGroupArtistId(id)) invalidResponse()
        return ArtistGroup(
            id = id,
            name = nullableString(data, "name").orEmpty(),
            aliases = stringArray(data.optJSONArray("aliases")),
            coverUrl = nullableString(data, "coverUrl")?.let(address::media),
            photo = data.optJSONObject("photo")?.let(::parseArtistPhoto),
            sources = stringArray(data.optJSONArray("sources")),
            members = parseGroupMembers(data.optJSONArray("members")),
            createdAt = nullableString(data, "createdAt"),
            updatedAt = nullableString(data, "updatedAt"),
        )
    }

    private fun parseGroupMembers(members: JSONArray?): List<ArtistGroupMember> =
        (0 until (members?.length() ?: 0)).mapNotNull { index ->
            val row = members?.optJSONObject(index) ?: return@mapNotNull null
            ArtistGroupMember(
                id = nullableString(row, "id") ?: return@mapNotNull null,
                source = nullableString(row, "source"),
                sourceId = nullableString(row, "sourceId"),
                name = nullableString(row, "name").orEmpty(),
                coverUrl = nullableString(row, "coverUrl")?.let(address::media),
                photo = row.optJSONObject("photo")?.let(::parseArtistPhoto),
                position = row.optInt("position", 0),
            )
        }

    private fun stringArray(array: JSONArray?): List<String> = (0 until (array?.length() ?: 0)).mapNotNull { index ->
        (array?.opt(index) as? String)?.trim()?.takeIf(String::isNotEmpty)
    }

    override fun browseAlbums(query: String, offset: Int, language: String, artist: String?): AlbumPage =
        browseAlbums(query, offset, language, artist, null)

    override fun browseAlbums(query: String, offset: Int, language: String, artist: String?, cursor: String?): AlbumPage =
        browseAlbums(query, offset, language, artist, cursor, source = null)

    override fun browseAlbums(query: String, offset: Int, language: String, artist: String?, cursor: String?, source: String?): AlbumPage {
        checkOffset(offset)
        val filter = languageFilter(language)
        val cleanQuery = catalogName(query)
        val cleanArtist = artist?.also { checkId(it, 3200) }
        val url = if (cleanQuery != null && cleanArtist == null) {
            address.endpoint("/api/tracks/search").newBuilder()
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("type", "albums")
                .addQueryParameter("limit", "20")
                .apply {
                    cursor?.let { addQueryParameter("cursor", it) }
                    filter?.let { addQueryParameter("language", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }
                .build()
        } else {
            address.endpoint("/api/albums").newBuilder()
                .addQueryParameter("limit", "20")
                .apply {
                    cursor?.let { addQueryParameter("cursor", it) }
                    cleanQuery?.let { addQueryParameter("q", it) }
                    filter?.let { addQueryParameter("language", it) }
                    cleanArtist?.let { addQueryParameter("artist", it) }
                    source?.takeIf(String::isNotBlank)?.let { addQueryParameter("source", it) }
                }.build()
        }
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("albums") ?: invalidResponse()
        val albums = (0 until rows.length()).map { parseAlbum(rows.optJSONObject(it) ?: invalidResponse()) }
        val nextCursor = nullableString(data, "nextCursor")
        val more = nextCursor != null
        val warnings = parseSourceWarnings(data.optJSONArray("sourceWarnings"))
        return AlbumPage(albums, offset + 20, more && offset + 20 <= 2000, more && offset + 20 > 2000, nextCursor, warnings)
    }

    private fun parseSourceWarnings(array: JSONArray?): List<SourceWarning> {
        if (array == null || array.length() == 0) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val source = (obj.optString("source").takeIf(String::isNotBlank) ?: continue).trim()
                if (source == "local") continue
                add(
                    SourceWarning(
                        source = source,
                        code = nullableString(obj, "code"),
                        reason = nullableString(obj, "reason"),
                        message = nullableString(obj, "message"),
                    ),
                )
            }
        }.distinctBy { it.source }
    }

    override fun artistCoverById(id: String): String? {
        if (!id.isArtistPhotoEntityId() || !id.isExternalArtistId()) throw ApiFailure(Failure.REQUEST)
        val artist = parseArtist(envelopeData(request(artistDetailUrl(id, 1, null))))
        if (artist.id != id) invalidResponse()
        return artist.coverUrl ?: artist.photo?.url ?: artist.thumbnailUrl
    }

    private fun artistDetailUrl(
        id: String,
        limit: Int,
        cursor: String?,
        visit: Boolean = false,
        source: String? = null,
    ): HttpUrl =
        address.endpoint("/api/artists").newBuilder().addPathSegment(id)
            .addQueryParameter("limit", limit.toString())
            .apply {
                cursor?.let { addQueryParameter("cursor", it) }
                if (visit) addQueryParameter("visit", "1")
                source?.trim()?.takeIf(String::isNotEmpty)?.let { addQueryParameter("source", it) }
            }.build()

    private fun artistPhotosUrl(artistId: String, vararg segments: String): HttpUrl {
        if (!artistId.isArtistPhotoEntityId()) throw ApiFailure(Failure.REQUEST)
        return address.endpoint("/api/artists").newBuilder().addPathSegment(artistId)
            .addPathSegment("photos").apply { segments.forEach { addPathSegment(it) } }.build()
    }

    override fun artistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace {
        val data = envelopeData(request(artistPhotosUrl(artistId)))
        return parseArtistPhotoWorkspace(data)
    }

    override fun artistPhotoCandidates(artistId: String, query: String?): List<ArtistPhotoCandidate> {
        val clean = query?.trim()?.takeIf(String::isNotEmpty)
        if (clean != null && (clean.length > 200 || clean.any { it.code < 32 || it.code == 127 })) {
            throw ApiFailure(Failure.REQUEST)
        }
        val body = JSONObject().apply { if (clean != null) put("query", clean) }
        val data = envelopeData(request(artistPhotosUrl(artistId, "candidates"), body, method = "POST"))
        val rows = data.optJSONArray("candidates") ?: invalidResponse()
        if (rows.length() > 64) invalidResponse()
        return (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            val id = requiredString(row, "id")
            if (id.length > 6500 || !Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matches(id)) invalidResponse()
            fun dimension(field: String): Int? = nullableCount(row, field)?.also { if (it > 100_000) invalidResponse() }
            ArtistPhotoCandidate(
                id = id,
                url = candidatePhotoUrl(requiredString(row, "url")),
                source = nullableString(row, "source"),
                width = dimension("width"),
                height = dimension("height"),
                credit = nullableString(row, "credit"),
                license = nullableString(row, "license"),
                licenseUrl = nullableString(row, "licenseUrl"),
                pageUrl = nullableString(row, "pageUrl"),
                albumTitle = nullableString(row, "albumTitle"),
                attribution = row.readArtistPhotoAttribution(),
            )
        }
    }

    override fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult {
        val data = envelopeData(request(artistPhotosUrl(artistId, "automatic"), revisionBody(expectedRevision), method = "POST"))
        val state = parseArtistPhotoWorkspace(data)
        val outcome = requiredString(data, "outcome")
        if (outcome !in setOf("updated", "unchanged", "no_match")) invalidResponse()
        return ArtistPhotoAutomaticResult(state.revision, state.managed, state.photo, state.mode, outcome)
    }

    override fun selectArtistPhoto(artistId: String, candidateId: String, expectedRevision: Long): ArtistPhotoWorkspace {
        if (candidateId.length > 6500 || !Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matches(candidateId)) {
            throw ApiFailure(Failure.REQUEST)
        }
        val body = revisionBody(expectedRevision).put("candidateId", candidateId)
        val data = envelopeData(request(artistPhotosUrl(artistId), body, method = "PUT"))
        return parseArtistPhotoWorkspace(data)
    }

    private fun parseArtistPhotoWorkspace(data: JSONObject): ArtistPhotoWorkspace {
        val revision = nonNegativeLong(data, "revision")
        val managed = data.opt("managed") as? Boolean ?: invalidResponse()
        val photo = if (data.isNull("photo")) null else parseArtistPhoto(data.optJSONObject("photo") ?: invalidResponse())
        val mode = nullableString(data, "mode")?.also { if (it !in setOf("manual", "automatic")) invalidResponse() }
        if (!managed && photo != null) invalidResponse()
        return ArtistPhotoWorkspace(revision, managed, photo, mode)
    }

    private fun parseArtistPhoto(data: JSONObject): ArtistPhoto {
        val url = hostedArtistPhotoUrl(requiredString(data, "url"))
        fun dimension(field: String): Int? = nullableCount(data, field)?.also { if (it > 100_000) invalidResponse() }
        val temporary = when (val value = data.opt("temporary")) {
            null, JSONObject.NULL -> false
            is Boolean -> value
            else -> invalidResponse()
        }
        return ArtistPhoto(
            url = url,
            source = nullableString(data, "source"),
            credit = nullableString(data, "credit"),
            license = nullableString(data, "license"),
            licenseUrl = nullableString(data, "licenseUrl"),
            pageUrl = nullableString(data, "pageUrl"),
            width = dimension("width"),
            height = dimension("height"),
            temporary = temporary,
            attribution = data.readArtistPhotoAttribution(),
        )
    }

    private fun hostedArtistPhotoUrl(raw: String): String {
        val value = raw.trim()
        if (!value.startsWith("/media/artist-photos/") && !value.startsWith(address.origin + "/media/artist-photos/")) {
            invalidResponse()
        }
        val url = try { address.endpoint(value) } catch (_: IllegalArgumentException) { invalidResponse() }
        if (!address.sameOrigin(url) || url.username.isNotEmpty() || url.password.isNotEmpty()) invalidResponse()
        if (url.encodedPath.length <= "/media/artist-photos/".length) invalidResponse()
        if (url.fragment != null) invalidResponse()
        if (url.queryParameterNames.any { it != "v" }) invalidResponse()
        url.queryParameter("v")?.let { if (!it.matches(Regex("\\d{1,18}"))) invalidResponse() }
        return url.toString()
    }

    private fun candidatePhotoUrl(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty() || value.startsWith("//")) invalidResponse()
        val absolute = value.startsWith("https://", ignoreCase = true)
        if (!absolute && !value.startsWith("/")) invalidResponse()
        val url = try { address.endpoint(value) } catch (_: IllegalArgumentException) { invalidResponse() }
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) invalidResponse()
        if (!absolute && !address.sameOrigin(url)) invalidResponse()
        return url.toString()
    }

    override fun languageCounts(): Map<String, Int> = languageCounts(includeUntagged = false)

    override fun languageCounts(includeUntagged: Boolean): Map<String, Int> {
        val builder = address.endpoint("/api/tracks").newBuilder()
            .addQueryParameter("counts", "language")
        if (includeUntagged) builder.addQueryParameter("includeUntagged", "1")
        val data = envelopeData(request(builder.build()))
        return data.keys().asSequence().associateWith { requiredInt(data, it) }
    }

    override fun randomSongs(limit: Int, exclude: List<String>): List<Song> {
        if (limit !in 1..50) throw ApiFailure(Failure.REQUEST)
        val url = address.endpoint("/api/tracks/random").newBuilder().addQueryParameter("limit", limit.toString())
            .apply { commaExclusions(exclude, 80)?.let { addQueryParameter("exclude", it) } }.build()
        return parseTracks(envelopeData(request(url)).optJSONArray("tracks") ?: invalidResponse())
    }

    override fun spotlightArtist(exclude: List<String>): SpotlightArtist? {
        val url = address.endpoint("/api/tracks/spotlight-artist").newBuilder()
            .apply { commaExclusions(exclude, 100)?.let { addQueryParameter("exclude", it) } }.build()
        val data = try {
            nullableEnvelopeData(request(url)) ?: return null
        } catch (error: ApiFailure) {
            if (error.httpStatus == 404 || error.code == "NOT_FOUND") return null
            throw error
        }
        return SpotlightArtist(
            requiredString(data, "artist"),
            requiredInt(data, "songCount"),
            parseTracks(data.optJSONArray("tracks") ?: invalidResponse()),
            nullableString(data, "photoUrl")?.let(address::media),
            nullableString(data, "coverUrl")?.let(address::media),
        )
    }

    override fun playStats(limit: Int, summaryOnly: Boolean): PlayStats = playStats(limit, summaryOnly, null)

    override fun playStats(limit: Int, summaryOnly: Boolean, days: Int?): PlayStats {
        if (limit !in 1..50) throw ApiFailure(Failure.REQUEST)
        if (days != null && days !in 1..30) throw ApiFailure(Failure.REQUEST)
        val url = address.endpoint("/api/account/play-events").newBuilder().addQueryParameter("limit", limit.toString())
            .apply {
                if (summaryOnly) addQueryParameter("view", "summary")
                if (days != null) addQueryParameter("days", days.toString())
            }.build()
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("tracks") ?: invalidResponse()
        val songs = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            RankedSong(
                parseTrackMetadata(row),
                nonNegativeLong(row, "playCount"),
                nonNegativeLong(row, "lastPlayedAt"),
            )
        }
        val window = if (data.has("window") && !data.isNull("window")) {
            val range = data.optJSONObject("window") ?: invalidResponse()
            val echoedDays = requiredInt(range, "days")
            val from = nonNegativeLong(range, "from")
            val to = nonNegativeLong(range, "to")
            if (days != null && echoedDays != days) invalidResponse()
            if (echoedDays !in 1..30 || from >= to || to - from != echoedDays * 86_400_000L) invalidResponse()
            PlayStatsWindow(echoedDays, from, to)
        } else null
        if (summaryOnly) {
            return PlayStats(songs, summaryOnly = true, window = window)
        }
        val counts = data.optJSONObject("playCounts") ?: invalidResponse()
        return PlayStats(
            songs,
            counts.keys().asSequence().associateWith { nonNegativeLong(counts, it) },
            nonNegativeLong(data, "totalPlays"),
            requiredInt(data, "totalUniqueSongs"),
            window = window,
        )
    }

    private fun JSONObject.optionalHistoryRevision(): Long? =
        if (isNull("historyRevision")) null else nonNegativeLong(this, "historyRevision")

    override fun accountHistory(): AccountHistory =
        parseAccountHistory(envelopeData(request("/api/account/history")))

    override fun removeAccountHistory(kind: HistoryKind, ids: List<String>?, expectedRevision: Long): AccountHistory {
        val body = revisionBody(expectedRevision).put("kind", kind.wire)
        if (ids != null) {
            if (kind == HistoryKind.COLLECTION || kind == HistoryKind.ALL || ids.size !in 1..100 ||
                ids.distinct().size != ids.size || ids.any { !validOpaqueEntityId(it) }) throw ApiFailure(Failure.REQUEST)
            body.put("ids", JSONArray(ids))
        }
        return parseAccountHistory(envelopeData(mutation(address.endpoint("/api/account/history"), "DELETE", body)))
    }

    private fun parseAccountHistory(data: JSONObject): AccountHistory {
        fun <T> records(key: String, limit: Int, parse: (JSONObject) -> T): List<ListeningRecord<T>> {
            val array = data.optJSONArray(key) ?: invalidResponse()
            if (array.length() > limit) invalidResponse()
            return (0 until array.length()).map { index ->
                val row = array.optJSONObject(index) ?: invalidResponse()
                val playedAt = nonNegativeLong(row, "playedAt")
                val count = nonNegativeLong(row, "playCount")
                val manual = nonNegativeLong(row, "manualCount")
                val lastManual = if (row.isNull("lastManualAt")) null else nonNegativeLong(row, "lastManualAt")
                if (playedAt == 0L || count == 0L || manual > count || (lastManual != null && lastManual > playedAt)) invalidResponse()
                ListeningRecord(parse(row), playedAt, count, manual, lastManual, requiredString(row, "lastEventId"))
            }.sortedByDescending { it.playedAt }
        }
        return AccountHistory(
            revision = nonNegativeLong(data, "revision"),
            tracks = records("tracks", 100, ::parseTrackMetadata).distinctBy { it.item.id },
            artists = records("artists", 40) { row ->
                parseArtist(row).canonicalDisplay().also { if (it.id?.let(::validOpaqueEntityId) != true) invalidResponse() }
            }.distinctBy { it.item.id },
            collections = records("collections", 40) { row ->
                val kind = requiredString(row, "kind")
                val id = requiredString(row, "id")
                if (kind !in setOf("album", "playlist") || !validOpaqueEntityId(id)) invalidResponse()
                ListeningCollection(kind, id, requiredString(row, "title"), nullableString(row, "artist").orEmpty(),
                    nullableString(row, "source"), nullableString(row, "coverUrl")?.let(address::media),
                    nullableString(row, "playlistKind"))
            }.distinctBy { it.item.kind to it.item.id },
        )
    }

    override fun submitPlayEvents(events: List<PlayEvent>): PlayEventReceipt {
        if (events.isEmpty()) return PlayEventReceipt(0, emptyList())
        if (events.size > 25) throw ApiFailure(Failure.REQUEST)
        val rows = JSONArray()
        events.forEach { event ->
            if (!event.eventId.matches(Regex("[A-Za-z0-9_-]{1,128}")) || event.playedAt !in 1..9_007_199_254_740_991L) {
                throw ApiFailure(Failure.REQUEST)
            }
            if (event.origin != null && event.mode == null) throw ApiFailure(Failure.REQUEST)
            val trackId = storedTrackIdForPlayEvent(event.songId) ?: throw ApiFailure(Failure.REQUEST)
            val row = JSONObject().put("eventId", event.eventId).put("trackId", trackId).put("playedAt", event.playedAt)
            event.mode?.let { row.put("mode", it.wire) }
            event.origin?.let { row.put("originKind", it.kind).put("originId", it.id) }
            rows.put(row)
        }
        val data = envelopeData(mutation(address.endpoint("/api/account/play-events"), "POST", JSONObject().put("events", rows)))
        val submitted = events.map { it.eventId }.toSet()
        val accepted = stringIds(data.optJSONArray("acceptedEventIds") ?: invalidResponse())
        val deferred = data.optJSONArray("deferredEventIds")?.let(::stringIds).orEmpty()
        val rejected = data.optJSONArray("rejectedEventIds")?.let(::stringIds).orEmpty()
        val recorded = if (data.has("recorded")) requiredInt(data, "recorded") else accepted.size
        if ((accepted + deferred + rejected).any { it !in submitted }) invalidResponse()
        if ((accepted + deferred + rejected).size != (accepted + deferred + rejected).toSet().size) invalidResponse()
        if (recorded > submitted.size) invalidResponse()
        return PlayEventReceipt(recorded, accepted, deferred, rejected, data.optionalHistoryRevision())
    }

    override fun imageSlot(purpose: String, targetId: String): ImageSlot {
        if (purpose !in setOf("avatar", "playlist") || (purpose == "avatar" && targetId != "avatar")) throw ApiFailure(Failure.REQUEST)
        checkImageId(targetId)
        val url = address.endpoint("/api/account/images/slots").newBuilder().addPathSegment(purpose).addPathSegment(targetId).build()
        return parseImageSlot(envelopeData(request(url)))
    }

    override fun uploadPlaylistCover(bytes: ByteArray): UserImage = uploadUserImage("playlist", 1024, bytes)

    override fun setPlaylistCover(id: String, imageId: String?, revision: Long): ImageSlot =
        setImageSlot("playlist", id, imageId, revision)

    override fun uploadAvatar(bytes: ByteArray): UserImage = uploadUserImage("avatar", 512, bytes)

    override fun setAvatar(imageId: String?, revision: Long): ImageSlot =
        setImageSlot("avatar", "avatar", imageId, revision)

    private fun uploadUserImage(purpose: String, expectedDimension: Int, bytes: ByteArray): UserImage {
        requireMutationSession()
        if (bytes.isEmpty() || bytes.size > 5 * 1024 * 1024) throw ApiFailure(Failure.REQUEST)
        val auth = session ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        val url = address.endpoint("/api/account/images/upload").newBuilder().addPathSegment(purpose).build()
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json").header("Origin", address.origin).header("X-Requested-With", "FlareTune")
            .header("X-FlareTune-Expected-Account", auth.account.id).header("X-CSRF-Token", auth.csrfToken)
            .post(bytes.copyOf().toRequestBody("image/webp".toMediaType()))
        val data = envelopeData(execute(builder.build()))
        val id = requiredString(data, "id").also { if (!it.matches(Regex("[A-Za-z0-9_-]{1,160}"))) invalidResponse() }
        val width = requiredInt(data, "width")
        val height = requiredInt(data, "height")
        val size = requiredInt(data, "byteSize")
        if (width != expectedDimension || height != expectedDimension || size !in 1..5 * 1024 * 1024 || size != bytes.size) invalidResponse()
        return UserImage(id, privateImageUrl(nullableString(data, "url"), id) ?: invalidResponse(), width, height, size)
    }

    private fun setImageSlot(purpose: String, targetId: String, imageId: String?, revision: Long): ImageSlot {
        checkImageId(targetId)
        imageId?.let(::checkImageId)
        revisionBody(revision)
        val url = address.endpoint("/api/account/images/slots").newBuilder()
            .addPathSegment(purpose).addPathSegment(targetId).build()
        val data = envelopeData(mutation(url, "PUT", JSONObject().put("imageId", imageId ?: JSONObject.NULL).put("revision", revision)))
        return parseImageSlot(data).also { if (it.imageId != imageId) invalidResponse() }
    }

    override fun discardUserImage(id: String) {
        checkImageId(id)
        val url = address.endpoint("/api/account/images").newBuilder().addPathSegment(id).build()
        nullableEnvelopeData(mutation(url, "DELETE", JSONObject()))
    }

    private fun checkImageId(id: String) {
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,160}"))) throw ApiFailure(Failure.REQUEST)
    }

    private fun parseImageSlot(data: JSONObject): ImageSlot {
        val id = nullableString(data, "imageId")
        if (id != null && !id.matches(Regex("[A-Za-z0-9_-]{1,160}"))) invalidResponse()
        return ImageSlot(id, privateImageUrl(nullableString(data, "url"), id), nonNegativeLong(data, "revision"))
    }

    private fun privateImageUrl(raw: String?, id: String?): String? {
        if (id == null) {
            if (raw != null) invalidResponse()
            return null
        }
        if (raw.isNullOrBlank()) invalidResponse()
        val url = try { address.endpoint(raw) } catch (_: IllegalArgumentException) { invalidResponse() }
        if (!address.sameOrigin(url) || url.encodedPath != "/api/account/images/$id" || url.query != null || url.fragment != null ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) invalidResponse()
        return url.toString()
    }

    private fun nullableCount(data: JSONObject, field: String): Int? =
        if (!data.has(field) || data.isNull(field)) null else requiredInt(data, field)

    private fun parseArtist(data: JSONObject): Artist {
        val id = nullableString(data, "id")
        val source = nullableString(data, "source")
        val songCount = nullableCount(data, "songCount")
        val albumCount = nullableCount(data, "albumCount")
        val coverUrl = nullableString(data, "coverUrl")?.let(address::media)
        val photo = data.optJSONObject("photo")?.let(::parseArtistPhoto)
        return Artist(
            name = requiredString(data, "name"),
            songCount = songCount ?: 0,
            albumCount = albumCount ?: 0,
            coverUrl = coverUrl,
            id = id,
            knownSongCount = songCount,
            knownAlbumCount = albumCount,
            source = source,
            photoAttribution = photo?.attribution,
            thumbnailUrl = nullableString(data, "thumbnailUrl")?.let(address::media),
            canonicalArtistId = nullableString(data, "canonicalArtistId")?.also { if (!validOpaqueEntityId(it)) invalidResponse() },
            canonicalSource = nullableString(data, "canonicalSource"),
            merged = data.optBoolean("merged", false),
            sources = stringArray(data.optJSONArray("sources")),
            photo = photo,
            aliases = stringArray(data.optJSONArray("aliases")),
        )
    }

    private fun checkOffset(offset: Int) { if (offset !in 0..2000) throw ApiFailure(Failure.REQUEST) }

    private fun catalogName(raw: String): String? = raw.trim().takeIf { it.isNotEmpty() }?.also {
        if (it.length > 300 || it.any { char -> char.code < 32 || char.code == 127 }) throw ApiFailure(Failure.REQUEST)
    }

    private fun commaExclusions(items: List<String>, maximumLength: Int): String? {
        if (items.isEmpty()) return null
        if (items.size > 20) throw ApiFailure(Failure.REQUEST)
        val value = items.joinToString(",") { item ->
            item.trim().also {
                if (it.isEmpty() || it.length > maximumLength || it.any { char -> char.code < 32 || char.code == 127 }) throw ApiFailure(Failure.REQUEST)
            }
        }
        if (value.length > 1000 || value.split(',').size > 20 || value.split(',').any { it.isBlank() }) throw ApiFailure(Failure.REQUEST)
        return value
    }

    private fun requiredInt(json: JSONObject, field: String): Int = nonNegativeLong(json, field)
        .also { if (it > Int.MAX_VALUE) invalidResponse() }.toInt()

    override fun song(id: String): Song {
        checkId(id, 256)
        val data = envelopeData(request(address.endpoint("/api/tracks").newBuilder().addPathSegment(id).build()))
        val song = parseTrack(data.optJSONObject("track") ?: data) ?: invalidResponse()
        if (song.id != id) invalidResponse()
        return song
    }

    override fun resolveSongs(ids: List<String>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        if (ids.size > 500) throw ApiFailure(Failure.REQUEST)
        ids.forEach { checkId(it, 256) }
        val requested = ids.distinct()
        val batches = mutableListOf<List<String>>()
        var batch = mutableListOf<String>()
        fun body(values: List<String>) = JSONObject().put("trackIds", JSONArray(values))
        requested.forEach { id ->
            val candidate = batch + id
            // The host limits each request to 200 IDs and 60 KiB of UTF-8.
            if (batch.isNotEmpty() && (candidate.size > 200 ||
                    body(candidate).toString().toByteArray(Charsets.UTF_8).size > 60 * 1024)) {
                batches += batch.toList()
                batch = mutableListOf()
            }
            batch += id
        }
        if (batch.isNotEmpty()) batches += batch.toList()
        val songs = mutableMapOf<String, Song>()

        fun resolveBatch(values: List<String>): Boolean {
            val payload = body(values)
            if (payload.toString().toByteArray(Charsets.UTF_8).size > 60 * 1024) throw ApiFailure(Failure.REQUEST)
            val data = envelopeData(request("/api/tracks/resolve", payload))
            val allowed = values.toSet()
            parseTracks(data.optJSONArray("tracks") ?: invalidResponse()).filter { it.id in allowed }
                .forEach { songs[it.id] = it }
            val warnings = data.optJSONArray("sourceWarnings") ?: return false
            return (0 until warnings.length()).any { index ->
                val reason = warnings.optJSONObject(index)?.opt("reason") as? String
                reason?.endsWith("_RESOLVE_PARTIAL") == true
            }
        }

        // The host resolves at most six cold YouTube tracks per request. IDs are opaque,
        // so give each omitted ID one bounded follow-up when the host reports a partial result.
        val omitted = batches.flatMap { values ->
            if (resolveBatch(values)) values.filterNot(songs::containsKey) else emptyList()
        }
        for (values in omitted.chunked(6)) {
            try {
                resolveBatch(values)
            } catch (error: ApiFailure) {
                val temporary = when (error.failure) {
                    Failure.NETWORK, Failure.RATE_LIMITED -> true
                    Failure.REQUEST -> error.httpStatus?.let { it in 500..599 } == true
                    else -> false
                }
                if (!temporary) throw error
                // Keep successful results when an optional follow-up cannot reach the source.
                break
            }
        }
        return requested.mapNotNull(songs::get)
    }

    override fun lyrics(songId: String, resultRef: String?): LyricDocument {
        val url = trackLyricsUrl(songId).newBuilder()
            .also { if (resultRef != null) { checkRef(resultRef); it.addQueryParameter("resultRef", resultRef) } }.build()
        return lyricPayload("read") { request(url, lyricOperation = "read") }
    }

    override fun translateLyrics(resultRef: String): LyricDocument {
        throw ApiFailure(Failure.REQUEST)
    }

    override fun translateLyrics(songId: String, resultRef: String): LyricDocument {
        checkRef(resultRef)
        val url = trackLyricsUrl(songId, "translate")
        return lyricPayload("translation") { request(url, JSONObject().put("resultRef", resultRef), "translation") }
    }

    override fun lyricTimeline(songId: String): LyricTimeline =
        parseLyricTimeline(envelopeData(request(trackLyricsUrl(songId))))

    override fun lyricWorkspace(songId: String): LyricWorkspace {
        val data = envelopeData(request(trackLyricsUrl(songId, "workspace")))
        val etag = nullableString(data, "etag")
        if (!data.has("etag") || etag?.let { !validTimelineTag(it) } == true) invalidResponse()
        val document = when (data.optString("status")) {
            "ready" -> {
                if (etag == null) invalidResponse()
                val lyrics = data.optJSONObject("lyrics") ?: invalidResponse()
                parseLyrics(lyrics).also { if (it.lines.isEmpty()) invalidResponse() }
            }
            "missing" -> LyricDocument()
            "instrumental" -> LyricDocument(instrumental = true, translationState = LyricTranslationStatus.NOT_NEEDED)
            else -> invalidResponse()
        }
        return LyricWorkspace(
            nullableString(data, "recordingVersion") ?: invalidResponse(),
            nonNegativeLong(data, "revision"),
            etag,
            document,
        )
    }

    override fun rescrapeLyrics(songId: String, workspace: LyricWorkspace): LyricDocument {
        return publishLyrics(trackLyricsUrl(songId, "rescrape"), lyricWorkspaceBody(workspace), workspace)
    }

    override fun searchLyricCandidates(songId: String, query: LyricSearchQuery): LyricCandidateSearchResult {
        checkLyricSearch(query)
        val url = trackLyricsUrl(songId, "candidates").newBuilder()
            .addQueryParameter("title", query.title)
            .addQueryParameter("artist", query.artist)
            .build()
        val data = envelopeData(request(url))
        val rows = data.optJSONArray("candidates") ?: invalidResponse()
        val candidates = (0 until minOf(rows.length(), 60)).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val source = row.opt("source") as? String ?: return@mapNotNull null
            val providerLyricId = row.opt("providerLyricId") as? String ?: return@mapNotNull null
            if (!lyricSourceId.matches(source) || !lyricProviderId.matches(providerLyricId)) return@mapNotNull null
            LyricCandidate(
                source, providerLyricId,
                (row.opt("matchedTitle") as? String)?.takeIf(String::isNotBlank) ?: query.title,
                (row.opt("matchedArtist") as? String)?.takeIf(String::isNotBlank) ?: query.artist,
                (row.opt("matchedAlbum") as? String)?.takeIf(String::isNotBlank),
            )
        }.distinctBy { it.source to it.providerLyricId }
        val customSources = candidates.map { it.source }.toSet() - builtInLyricSources
        return LyricCandidateSearchResult(
            candidates,
            if (customSources.isEmpty()) emptyMap() else lyricSourceNames(customSources),
            data.opt("truncated") == true || (data.optJSONArray("warnings")?.length() ?: 0) > 0 || rows.length() != candidates.size,
        )
    }

    private fun lyricSourceNames(sources: Set<String>): Map<String, String> {
        val data = try {
            envelopeData(request("/api/lyrics/sources"))
        } catch (error: ApiFailure) {
            if (error.failure in setOf(Failure.SESSION_EXPIRED, Failure.RETIRED)) throw error
            return emptyMap()
        }
        val rows = data.optJSONArray("details") ?: return emptyMap()
        return buildMap {
            repeat(minOf(rows.length(), 10)) { index ->
                val row = rows.optJSONObject(index) ?: return@repeat
                val id = row.opt("id") as? String ?: return@repeat
                val name = row.opt("name") as? String ?: return@repeat
                if (id in sources && name.isNotBlank() && name.length <= 80) put(id, name)
            }
        }
    }

    override fun inspectLyricCandidate(
        songId: String, query: LyricSearchQuery, candidate: LyricCandidate,
    ): LyricCandidatePreview = inspectLyricCandidates(songId, query, listOf(candidate)).getValue(candidate).getOrThrow()

    override fun inspectLyricCandidates(
        songId: String, query: LyricSearchQuery, candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> {
        val requested = candidates.associateBy { it.source to it.providerLyricId }
        if (candidates.size !in 1..12 || requested.size != candidates.size) throw ApiFailure(Failure.REQUEST)
        val entries = JSONArray()
        candidates.forEach { entries.put(lyricCandidateIdentity(it)) }
        val body = JSONObject().put("candidates", entries).withLyricSearch(query)
        val url = trackLyricsUrl(songId, "candidates", "inspect")
        val data = envelopeData(mutation(url, "POST", body))
        val results = data.optJSONArray("results") ?: invalidResponse()
        if (results.length() != requested.size) invalidResponse()
        return buildMap {
            repeat(results.length()) { index ->
                val item = results.optJSONObject(index) ?: invalidResponse()
                val key = requiredString(item, "source") to requiredString(item, "providerLyricId")
                val candidate = requested[key] ?: invalidResponse()
                if (containsKey(candidate)) invalidResponse()
                val inspection = try {
                    when (item.opt("state")) {
                        "ready" -> Result.success(parseLyricCandidatePreview(item, candidate.source))
                        "error" -> Result.failure(candidateInspectionFailure(item))
                        else -> invalidResponse()
                    }
                } catch (error: ApiFailure) {
                    Result.failure(error)
                }
                put(candidate, inspection)
            }
        }
    }

    private fun candidateInspectionFailure(item: JSONObject): ApiFailure {
        val reason = machineField(item.optJSONObject("error"), "code") ?: invalidResponse()
        return when {
            reason == "candidate_not_found" -> ApiFailure(Failure.REQUEST, 404, "LYRIC_CANDIDATE_NOT_FOUND", reason)
            reason.endsWith("_rate_limited") -> ApiFailure(Failure.RATE_LIMITED, 429, "RATE_LIMITED", reason)
            else -> ApiFailure(Failure.REQUEST, 503, "LYRIC_SOURCE_UNAVAILABLE", reason)
        }
    }

    override fun applyLyricCandidate(
        songId: String, workspace: LyricWorkspace, query: LyricSearchQuery, candidate: LyricCandidate,
    ): LyricDocument {
        val body = lyricCandidateIdentity(candidate, lyricWorkspaceBody(workspace)).withLyricSearch(query)
        return publishLyrics(trackLyricsUrl(songId, "candidates", "apply"), body, workspace)
    }

    private fun checkLyricSearch(query: LyricSearchQuery) {
        if (listOf(query.title, query.artist).any { text -> text.length > 300 || text.any { it.code < 32 || it.code == 127 } }) {
            throw ApiFailure(Failure.REQUEST)
        }
    }

    private fun JSONObject.withLyricSearch(query: LyricSearchQuery): JSONObject {
        checkLyricSearch(query)
        return put("searchTitle", query.title).put("searchArtist", query.artist)
    }

    private fun lyricCandidateIdentity(candidate: LyricCandidate, body: JSONObject = JSONObject()): JSONObject {
        if (!lyricSourceId.matches(candidate.source) || !lyricProviderId.matches(candidate.providerLyricId)) {
            throw ApiFailure(Failure.REQUEST)
        }
        return body.put("source", candidate.source).put("providerLyricId", candidate.providerLyricId)
    }

    private fun lyricWorkspaceBody(workspace: LyricWorkspace): JSONObject = revisionBody(workspace.revision)
        .put("recordingVersion", workspace.recordingVersion)
        .put("etag", workspace.etag ?: JSONObject.NULL)

    private fun publishLyrics(url: HttpUrl, body: JSONObject, workspace: LyricWorkspace): LyricDocument {
        val published = envelopeData(mutation(url, "POST", body))
        if (published.opt("status") != "ready" || published.opt("recordingVersion") != workspace.recordingVersion ||
            nonNegativeLong(published, "revision") <= workspace.revision
        ) invalidResponse()
        return parseLyrics(published)
    }

    override fun saveLyricTimeline(songId: String, deltaMs: Int, etag: String): LyricTimeline {
        if (deltaMs !in -5000..5000 || !validTimelineTag(etag)) throw ApiFailure(Failure.REQUEST)
        val body = JSONObject().put("deltaMs", deltaMs).put("etag", etag)
        return parseLyricTimeline(envelopeData(mutation(trackLyricsUrl(songId), "PUT", body)))
    }

    private fun trackLyricsUrl(songId: String, vararg extraSegments: String): HttpUrl {
        checkId(songId, 256)
        if (songId.any { it == '/' || it == '\\' }) throw ApiFailure(Failure.REQUEST)
        return address.endpoint("/api/tracks").newBuilder().addPathSegment(songId).addPathSegment("lyrics").apply {
            extraSegments.forEach { addPathSegment(it) }
        }.build()
    }

    private fun validTimelineTag(value: String) =
        value.length in 1..256 && value.none { it.code < 32 || it.code == 127 }

    private fun parseLyricTimeline(data: JSONObject): LyricTimeline {
        val etag = requiredString(data, "etag").also { if (!validTimelineTag(it)) invalidResponse() }
        val mode = requiredString(data, "syncMode").also { if (it !in setOf("line", "word")) invalidResponse() }
        val rows = data.optJSONArray("lines") ?: invalidResponse()
        if (rows.length() !in 1..2000) invalidResponse()
        var wordsRead = 0
        val lines = List(rows.length()) { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            val text = requiredString(row, "text").also { if (it.length > 4000) invalidResponse() }
            fun time(key: String): Double? = if (row.isNull(key)) null else lyricTime(row.opt(key)) ?: invalidResponse()
            val start = time("time")
            val end = time("endTime")
            if (end != null && (start == null || end < start)) invalidResponse()
            val rawWords = row.optJSONArray("words")
            if (!row.isNull("words") && rawWords == null) invalidResponse()
            wordsRead += rawWords?.length() ?: 0
            if (wordsRead > 20000) invalidResponse()
            val words = parseWords(rawWords, text, start, end)
            if ((rawWords?.length() ?: 0) != words.size) invalidResponse()
            LyricLine(text, nullableString(row, "tlyric"), start, end, words)
        }
        if (lines.none { it.timeSeconds != null }) invalidResponse()
        val translated = lines.any { !it.translation.isNullOrBlank() }
        return LyricTimeline(
            etag,
            LyricDocument(
                lines = lines, syncMode = mode,
                translationState = if (translated) LyricTranslationStatus.READY else LyricTranslationStatus.UNAVAILABLE,
                translationLanguage = nullableString(data, "translationLanguage"),
                interludes = data.readLyricInterludes(),
            ),
        )
    }

    private fun lyricPayload(operation: String, load: () -> JSONObject): LyricDocument {
        var payload: JSONObject? = null
        try {
            payload = load()
            // After translation starts, the heartbeat has already committed the HTTP status.
            if (operation == "translation" && payload.opt("ok") == false) {
                val status = requiredInt(payload, "code").takeIf { it in 400..599 } ?: invalidResponse()
                val code = machineField(payload, "error") ?: invalidResponse()
                val failure = when (status) {
                    401 -> Failure.SESSION_EXPIRED
                    403 -> Failure.FORBIDDEN
                    429 -> Failure.RATE_LIMITED
                    else -> Failure.REQUEST
                }
                LyricsDiagnostics.http(operation, status, code)
                throw ApiFailure(failure, status, code)
            }
            val document = parseLyrics(envelopeData(payload))
            LyricsDiagnostics.parsed(operation, payload, failed = false)
            return document
        } catch (error: ApiFailure) {
            payload?.let {
                LyricsDiagnostics.parsed(operation, it, failed = true)
                DiagnosticEvents.record(
                    if (operation == "translation") DiagnosticOperation.LYRICS_TRANSLATION else DiagnosticOperation.LYRICS,
                    DiagnosticEvents.failure(error),
                )
            }
            throw error
        }
    }

    private fun languageFilter(language: String, allowUntagged: Boolean = false): String? {
        if (language == "all") return null
        if (allowUntagged && language == "untagged") return language
        if (language !in ALL_LANGUAGES.split(',')) throw ApiFailure(Failure.REQUEST)
        return language
    }

    private fun envelopeData(json: JSONObject): JSONObject {
        if (json.opt("ok") != true) invalidResponse()
        return json.optJSONObject("data") ?: invalidResponse()
    }

    private fun nullableEnvelopeData(json: JSONObject): JSONObject? {
        if (json.opt("ok") != true) invalidResponse()
        return if (!json.has("data") || json.isNull("data")) null else json.optJSONObject("data") ?: invalidResponse()
    }

    private fun parsePlaylist(json: JSONObject): PlaylistSummary {
        val id = requiredString(json, "id")
        val kind = requiredString(json, "kind")
        if (id.length > 240 || kind !in setOf("favorite", "regular")) invalidResponse()
        val covers = json.optJSONArray("previewCovers") ?: JSONArray()
        return PlaylistSummary(
            id, requiredString(json, "name"), kind, nullableString(json, "description") ?: "",
            nonNegativeInt(json, "songCount", 0), nonNegativeLong(json, "revision"),
            (0 until covers.length()).mapNotNull { index ->
                val raw = covers.opt(index) as? String ?: invalidResponse()
                address.media(raw)
            },
            nullableString(json, "customCoverUrl")?.let(address::media),
            nonNegativeLong(json, "createdAt", 0), nonNegativeLong(json, "updatedAt", 0),
            coverRevision = nonNegativeLong(json, "coverRevision", 0),
        )
    }

    private fun parseAlbum(json: JSONObject): Album {
        val id = requiredString(json, "id")
        val title = requiredString(json, "title").trim()
        val source = nullableString(json, "source")
        val artist = nullableString(json, "artist")?.trim().orEmpty()
        if (id.length > 3200 || id in setOf(".", "..") || title.isBlank()) invalidResponse()
        val count = nullableCount(json, "trackCount") ?: nullableCount(json, "songCount")
        val artistId = nullableString(json, "artistId")?.takeIf(::validOpaqueEntityId)
        return Album(id, title, artist, nullableString(json, "coverUrl")?.let(address::media), count ?: 0,
            knownTrackCount = count, source = source, artistId = artistId)
    }

    private fun parseTracks(array: JSONArray): List<Song> = (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.let(::parseTrack)
    }.distinctBy { it.id }

    private fun parseTrack(row: JSONObject): Song? {
        val id = (row.opt("id") as? String)?.takeIf { it.isNotBlank() } ?: return null
        val mediaUrl = nullableString(row, "mediaUrl")?.let(address::media).orEmpty()
        val links = songRelations(row, id)
        val mediaType = (nullableString(row, "mediaType") ?: "audio").also {
            if (it !in setOf("audio", "video")) invalidResponse()
        }
        val capabilitiesObj = row.optJSONObject("capabilities")
        val capabilities = if (capabilitiesObj != null) {
            TrackCapabilities(
                stream = capabilitiesObj.optBoolean("stream", mediaUrl.isNotBlank()),
                seek = capabilitiesObj.optBoolean("seek", true),
                cacheable = capabilitiesObj.optBoolean("cacheable", false),
                offline = capabilitiesObj.optBoolean("offline", false),
            )
        } else {
            TrackCapabilities(stream = mediaUrl.isNotBlank(), seek = true, cacheable = false, offline = false)
        }
        val availabilityObj = row.optJSONObject("availability")
        val availability = when {
            availabilityObj != null -> TrackAvailability(
                status = AvailabilityStatus.fromWire(nullableString(availabilityObj, "status")),
                reason = nullableString(availabilityObj, "reason"),
            )
            row.has("availability") && !row.isNull("availability") -> TrackAvailability(
                status = AvailabilityStatus.fromWire(row.opt("availability") as? String),
            )
            else -> TrackAvailability()
        }
        return Song(
            id = id,
            title = (row.opt("title") as? String).orEmpty().ifBlank { id },
            artist = (row.opt("artist") as? String).orEmpty(),
            album = (row.opt("album") as? String).orEmpty(),
            durationSeconds = row.optDouble("duration", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0,
            audioUrl = mediaUrl,
            coverUrl = nullableString(row, "coverUrl")?.let(address::media),
            language = nullableString(row, "language"),
            source = links.source,
            artists = links.artists,
            artistId = links.artistId,
            albumId = links.albumId,
            mediaType = mediaType,
            recordingVersion = nullableString(row, "recordingVersion")?.validRecordingVersion(),
            capabilities = capabilities,
            availability = availability,
            trackNumber = nullableCount(row, "trackNumber"),
            discNumber = nullableCount(row, "discNumber"),
            cataloged = row.opt("cataloged") as? Boolean,
        ).withAudioFacts(row)
    }

    private fun Song.withAudioFacts(row: JSONObject): Song = copy(
        audioSizeBytes = (row.opt("fileSize") as? Number ?: row.opt("audioSizeBytes") as? Number)?.let { size ->
            size.toLong().takeIf { it > 0 && it.toDouble() == size.toDouble() }
        },
        audioSha256 = (row.opt("sha256") as? String ?: row.opt("audioSha256") as? String)?.takeIf {
            it.matches(Regex("[a-fA-F0-9]{64}"))
        },
        trackGainDb = (row.opt("trackGainDb") as? Number)?.toDouble()?.takeIf(Double::isFinite),
        trackPeak = (row.opt("trackPeak") as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 },
    )

    private fun parseLyricCandidatePreview(item: JSONObject, source: String): LyricCandidatePreview {
        val lyrics = item.optJSONObject("lyrics") ?: invalidResponse()
        val rows = lyrics.optJSONArray("lines") ?: invalidResponse()
        val requestedMode = requiredString(lyrics, "syncMode")
        if ((lyrics.opt("version") as? Number)?.toDouble() != 2.0 || lyrics.opt("source") != source ||
            requiredString(lyrics, "format") !in lyricFormats || rows.length() > 2000 || requestedMode !in lyricSyncModes ||
            item.opt("syncMode") != requestedMode
        ) invalidResponse()
        val translationAvailable = item.opt("translationAvailable") as? Boolean ?: invalidResponse()
        val translation = if (translationAvailable) item.optJSONObject("translation") ?: invalidResponse() else null
        val paired = translation?.let { parsePairedLyricTranslation(it, rows.length()) }
        val (lines, mode) = parseLyricLines(rows, requestedMode, paired)
        val ranking = item.optJSONObject("ranking") ?: invalidResponse()
        if (!ranking.has("score")) invalidResponse()
        return LyricCandidatePreview(
            lines = lines,
            syncMode = mode,
            score = if (ranking.isNull("score")) null else requiredInt(ranking, "score"),
            versionPoints = requiredInt(ranking, "version"),
            syncPoints = requiredInt(ranking, "sync"),
            translationPoints = requiredInt(ranking, "translation"),
            versionEvidence = requiredString(ranking, "versionEvidence"),
            translationAvailable = translationAvailable,
            translationLanguage = translation?.let { nullableString(it, "language") },
            rankingUsesSearch = item.opt("rankingUsesSearch") == true,
            durationDeltaSeconds = (ranking.opt("durationDelta") as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 },
            interludes = if (mode == "none") emptyList() else lyrics.readLyricInterludes(),
        )
    }

    private fun parseLyrics(data: JSONObject): LyricDocument {
        if ((data.opt("version") as? Number)?.toDouble() != 2.0) invalidResponse()
        val rows = data.optJSONArray("lines") ?: invalidResponse()
        if (data.optString("status") == "not_found") {
            if (rows.length() != 0 || data.opt("syncMode") != "none") invalidResponse()
            return LyricDocument()
        }
        if (data.optString("status") == "not_needed" && data.optString("reason") == "instrumental") {
            val translation = data.optJSONObject("translation") ?: invalidResponse()
            if (rows.length() != 0 || data.opt("syncMode") != "none" || !data.isNull("source") || !data.isNull("format") ||
                translation.opt("supported") != false || translation.opt("state") != "not_needed") invalidResponse()
            return LyricDocument(instrumental = true, translationState = LyricTranslationStatus.NOT_NEEDED)
        }
        if (rows.length() !in 1..2000) invalidResponse()
        if (requiredString(data, "format") !in lyricFormats) invalidResponse()
        requiredString(data, "source")
        val requestedMode = requiredString(data, "syncMode")
        if (requestedMode !in lyricSyncModes) invalidResponse()
        val ref = requiredString(data, "resultRef").also { if (it.length > 8500) invalidResponse() }
        val sourceId = requiredString(data, "sourceId")
        val translation = data.optJSONObject("translation") ?: invalidResponse()
        val supported = translation.opt("supported") as? Boolean ?: invalidResponse()
        val translationState = when (requiredString(translation, "state")) {
            "idle" -> LyricTranslationStatus.IDLE
            "pending" -> LyricTranslationStatus.PENDING
            "ready" -> LyricTranslationStatus.READY
            "failed" -> LyricTranslationStatus.FAILED
            "unavailable" -> LyricTranslationStatus.UNAVAILABLE
            "not_needed" -> LyricTranslationStatus.NOT_NEEDED
            else -> invalidResponse()
        }
        if (data.has("translationState") && data.opt("translationState") != translation.getString("state")) invalidResponse()
        if (data.has("translationAvailable") && data.opt("translationAvailable") != (translationState == LyricTranslationStatus.READY)) invalidResponse()
        val paired = if (translationState == LyricTranslationStatus.READY) {
            if (!supported) invalidResponse()
            parsePairedLyricTranslation(translation, rows.length())
        } else null
        val (lines, mode) = parseLyricLines(rows, requestedMode, paired)
        return LyricDocument(
            lines, false, ref, translationState, supported, sourceId, mode,
            translationLanguage = nullableString(translation, "language"),
            translationTargetLanguage = nullableString(translation, "targetLanguage"),
            interludes = if (mode == "none") emptyList() else data.readLyricInterludes(),
        )
    }

    private fun parsePairedLyricTranslation(translation: JSONObject, lineCount: Int): List<String> {
        val values = translation.optJSONArray("lines") ?: invalidResponse()
        if (values.length() != lineCount) invalidResponse()
        return (0 until lineCount).map { index ->
            (values.opt(index) as? String)?.takeIf { it.length <= 4000 && !it.contains('\n') && !it.contains('\r') } ?: invalidResponse()
        }.also { if (it.none(String::isNotBlank)) invalidResponse() }
    }

    private fun parseLyricLines(rows: JSONArray, requestedMode: String, paired: List<String>?): Pair<List<LyricLine>, String> {
        var badWords = false
        var totalWords = 0
        val lines = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: invalidResponse()
            val text = requiredString(row, "text").also { if (it.length > 4000) invalidResponse() }
            val time = lyricTime(row.opt("time"))
            val end = lyricTime(row.opt("endTime"))?.takeIf { time != null && it >= time }
            val rawWords = row.optJSONArray("words")
            totalWords += rawWords?.length() ?: 0
            if (totalWords > 20000) invalidResponse()
            val words = parseWords(rawWords, text, time, end)
            if (row.has("words") && !row.isNull("words") && (rawWords == null || (rawWords.length() > 0 && words.isEmpty()))) badWords = true
            val translated = if (paired != null) paired[index] else nullableString(row, "tlyric")
            LyricLine(text, translated?.takeIf(String::isNotBlank), time, end, words)
        }
        val hasTimes = lines.any { it.timeSeconds != null }
        val mode = when {
            requestedMode == "none" || !hasTimes -> "none"
            requestedMode == "word" && !badWords && lines.any { it.words.isNotEmpty() } -> "word"
            else -> "line"
        }
        return lines to mode
    }

    private fun parseWords(rows: JSONArray?, text: String, time: Double?, end: Double?): List<LyricWord> {
        if (rows == null || rows.length() == 0 || time == null) return emptyList()
        val words = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: return emptyList()
            val token = row.opt("text") as? String ?: return emptyList()
            val start = lyricTime(row.opt("startTime")) ?: return emptyList()
            val finish = lyricTime(row.opt("endTime")) ?: return emptyList()
            if (token.isEmpty() || token.length > 500 || start < time || finish < start || (end != null && finish > end + 0.002)) return emptyList()
            LyricWord(token, start, finish)
        }
        if (words.joinToString("") { it.text } != text) return emptyList()
        if (words.zipWithNext().any { (left, right) -> right.startTimeSeconds < left.startTimeSeconds || right.startTimeSeconds + 0.002 < left.endTimeSeconds }) return emptyList()
        return words
    }

    private fun requiredString(json: JSONObject, field: String): String = (json.opt(field) as? String)?.takeIf(String::isNotBlank) ?: invalidResponse()
    private fun nullableString(json: JSONObject, field: String): String? = when {
        !json.has(field) || json.isNull(field) -> null
        else -> json.opt(field) as? String ?: invalidResponse()
    }

    private fun nonNegativeLong(json: JSONObject, field: String, fallback: Long? = null): Long {
        if (!json.has(field)) return fallback ?: invalidResponse()
        val number = json.opt(field) as? Number ?: invalidResponse()
        val value = number.toDouble()
        if (!value.isFinite() || value < 0 || value > 9_007_199_254_740_991.0 || value != number.toLong().toDouble()) invalidResponse()
        return number.toLong()
    }

    private fun nonNegativeInt(json: JSONObject, field: String, fallback: Int): Int = nonNegativeLong(json, field, fallback.toLong())
        .also { if (it > Int.MAX_VALUE) invalidResponse() }.toInt()

    private fun checkId(id: String, maximum: Int) {
        if (id.isBlank() || id.length > maximum || id != id.trim() || id in setOf(".", "..") ||
            id.startsWith("../") || id.startsWith("..\\") || "/../" in id || "\\..\\" in id ||
            id.endsWith("/..") || id.endsWith("\\..") || id.any { it.code < 32 || it.code == 127 }) {
            throw ApiFailure(Failure.REQUEST)
        }
    }

    private fun checkRef(ref: String) {
        if (ref.isBlank() || ref.length > 8500 || ref.any { it.code < 32 || it.code == 127 }) throw ApiFailure(Failure.REQUEST)
    }

    private fun invalidResponse(): Nothing = throw ApiFailure(Failure.INVALID_RESPONSE)

    private companion object {
        val lyricSourceId = Regex("[a-z0-9][a-z0-9_]{0,63}")
        val lyricProviderId = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,255}")
        val builtInLyricSources = setOf("lrclib", "youtube")
        val lyricFormats = setOf("krc", "lyricsfile", "lrc", "plain")
        val lyricSyncModes = setOf("word", "line", "none")
        const val ALL_LANGUAGES = "zh,en,ja,ko,instrumental,ru,es,fr,de,sv,vi,yue,it,th,pt,other"
    }
}
