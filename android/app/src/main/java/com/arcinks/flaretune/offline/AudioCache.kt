package com.arcinks.flaretune.offline

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.io.IOException
import java.util.TreeSet

internal fun String.validRecordingVersion(): String? = trim().takeIf {
    it.length in 1..256 && it.none { ch -> ch.code < 0x20 || ch.code == 0x7f }
}

internal fun normalizeEtagValue(raw: String): String = raw.trim().let {
    if (it.length >= 2 && it.first() == '"' && it.last() == '"') it.substring(1, it.lastIndex) else it
}

internal fun etagMatches(etagHeader: String?, expectedVersion: String): Boolean {
    val actual = etagHeader?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/") } ?: return false
    return actual == expectedVersion || normalizeEtagValue(actual) == normalizeEtagValue(expectedVersion)
}

internal fun ifMatchHeader(version: String): String =
    if (version.length >= 2 && version.first() == '"' && version.last() == '"') version else "\"$version\""

/** A restored queue entry without a resolved online or local media source. */
internal fun Uri.pendingPlaybackSongId(): String? {
    if (scheme != "flaretune" || encodedAuthority != "pending" || encodedQuery != null || encodedFragment != null) return null
    return pathSegments.singleOrNull()?.takeIf { encodedPath == "/${Uri.encode(it)}" }
}

internal class PendingPlaybackSourceException : IOException("Playback source has not been resolved")

@OptIn(UnstableApi::class)
internal class AudioCache(
    private val context: Context,
    private val root: File,
    private val limit: () -> Long,
    private val onChanged: () -> Unit,
) {
    private val caches = mutableMapOf<String, Pair<SimpleCache, AdjustableLru>>()
    private val database by lazy { StandaloneDatabaseProvider(context) }

    private fun partition(owner: String): Pair<SimpleCache, AdjustableLru> = synchronized(caches) {
        caches.getOrPut(owner) {
            val lru = AdjustableLru(limit, onChanged)
            SimpleCache(root.resolve(owner), lru, database) to lru
        }
    }

    fun trim() {
        val partitions = synchronized(caches) {
            root.listFiles().orEmpty().filter { it.isDirectory && OWNER_KEY.matches(it.name) }.forEach { directory ->
                runCatching { partition(directory.name) }
            }
            caches.values.toList()
        }
        partitions.forEach { (cache, evictor) -> synchronized(cache) { evictor.trim(cache, 0) } }
        var excess = partitions.sumOf { (cache, _) -> cache.cacheSpace } - limit()
        if (excess <= 0) return
        val oldest = partitions.flatMap { (cache, _) ->
            cache.keys.flatMap { key -> cache.getCachedSpans(key).map { span -> cache to span } }
        }.sortedBy { (_, span) -> span.lastTouchTimestamp }
        for ((cache, span) in oldest) {
            if (excess <= 0) break
            cache.removeSpan(span)
            excess -= span.length
        }
    }

    fun bytes(owner: String): Long = partition(owner).first.cacheSpace

    fun clear(owner: String) {
        val cache = partition(owner).first
        cache.keys.forEach(cache::removeResource)
    }

    fun completeLength(owner: String, key: String): Long? {
        val cache = partition(owner).first
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length.takeIf { it > 0 && cache.isCached(key, 0, it) }
    }

    fun source(owner: String, upstream: DataSource.Factory? = null): DataSource {
        val cache = partition(owner).first
        return CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(upstream?.let {
                CacheDataSink.Factory().setCache(cache).setFragmentSize(CACHE_FRAGMENT_BYTES)
            })
            .setUpstreamDataSourceFactory(upstream)
            .createDataSource()
    }

    private class AdjustableLru(private val limit: () -> Long, private val changed: () -> Unit) : CacheEvictor {
        private val spans = TreeSet(compareBy<CacheSpan> { it.lastTouchTimestamp }.thenComparator { a, b -> a.compareTo(b) })
        private var bytes = 0L

        fun trim(cache: Cache, needed: Long) {
            while (spans.isNotEmpty() && bytes + needed > limit()) {
                val span = spans.first()
                cache.removeSpan(span)
            }
        }

        override fun requiresCacheSpanTouches(): Boolean = true
        override fun onCacheInitialized() = Unit
        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length != C.LENGTH_UNSET.toLong()) trim(cache, length)
        }
        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            if (spans.add(span)) bytes += span.length
            trim(cache, 0)
            changed()
        }
        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            if (spans.remove(span)) bytes -= span.length
            changed()
        }
        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            if (spans.remove(oldSpan)) spans.add(newSpan)
        }
    }

    companion object {
        private const val CACHE_FRAGMENT_BYTES = 2L * 1024 * 1024
        private val OWNER_KEY = Regex("[0-9a-f]{64}")
    }
}

/** Selects a transport once per open and checks authority before exposing each buffer. */
@OptIn(UnstableApi::class)
internal class RoutedAudioSource(
    private val authorized: () -> Boolean,
    private val select: (DataSpec) -> Pair<DataSource, DataSpec>,
) : DataSource {
    private var delegate: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        checkAuthorized()
        val (source, request) = select(dataSpec)
        checkAuthorized()
        delegate = source
        listeners.forEach(source::addTransferListener)
        return source.open(request).also { checkAuthorized() }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        checkAuthorized()
        return requireNotNull(delegate).read(buffer, offset, length).also { bytes ->
            if (!authorized()) {
                if (bytes > 0) buffer.fill(0.toByte(), offset, offset + bytes)
                throw IOException("Retired media connection")
            }
        }
    }

    override fun getUri(): Uri? = delegate?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()
    override fun close() {
        try { delegate?.close() } finally { delegate = null }
    }

    private fun checkAuthorized() {
        if (!authorized()) throw IOException("Retired media connection")
    }
}

@OptIn(UnstableApi::class)
internal fun versionedUpstream(
    version: String,
    originMatches: (Uri) -> Boolean,
    factory: DataSource.Factory,
): DataSource.Factory = DataSource.Factory {
    val upstream = factory.createDataSource()
    object : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            if (!originMatches(dataSpec.uri)) throw IOException("Unsupported media origin")
            val size = upstream.open(dataSpec.withAdditionalHeaders(mapOf("If-Match" to ifMatchHeader(version), "Accept-Encoding" to "identity")))
            val etag = upstream.responseHeaders.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.singleOrNull()
            if (upstream.uri?.let(originMatches) != true || !etagMatches(etag, version)) {
                upstream.close()
                throw IOException("Media version changed")
            }
            return size
        }
    }
}
