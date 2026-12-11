package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.offline.OfflineMediaRepository
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.DownloadPrompt
import com.arcinks.flaretune.ui.DownloadTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the confirmation and account-scoped commands for the existing offline repository. */
internal class OfflineDownloadActions(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val mutable: MutableStateFlow<ClientUiState>,
    private val offlineMedia: OfflineMediaRepository?,
    private val current: () -> ActiveConnection?,
    private val generation: () -> Long,
    private val valid: (Long, ActiveConnection) -> Boolean,
    private val online: (ActiveConnection) -> Boolean,
) {
    private var downloadRequestId = 0L
    private var downloadRequestJob: Job? = null
    private var downloadIntent: PendingDownload? = null

    fun cancelPrompt() {
        downloadRequestJob?.cancel()
        downloadIntent = null
    }

    private data class PendingDownload(val id: Long, val owner: ActiveConnection, val songs: List<Song>)

    fun requestDownload(target: DownloadTarget) {
        val media = offlineMedia ?: return
        val owner = current() ?: return
        val id = ++downloadRequestId
        val ticket = generation()
        val snapshot = mutable.value
        val connected = online(owner)
        cancelPrompt()
        mutable.value = snapshot.copy(downloadPrompt = DownloadPrompt(id, target), offlineNotice = null)
        downloadRequestJob = scope.launch {
            try {
                val songs = withContext(ioDispatcher) { resolveDownloadTarget(target, owner, snapshot, connected) }
                if (!valid(ticket, owner) || mutable.value.downloadPrompt?.id != id) return@launch
                val preview = media.previewDownload(songs, owner)
                if (!valid(ticket, owner) || mutable.value.downloadPrompt?.id != id) return@launch
                downloadIntent = PendingDownload(id, owner, preview.songs)
                mutable.value = mutable.value.copy(downloadPrompt = DownloadPrompt(id, target, preview.estimate))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, owner) && mutable.value.downloadPrompt?.id == id) {
                    mutable.value = mutable.value.copy(downloadPrompt = DownloadPrompt(id, target, failed = true))
                }
            }
        }
    }

    fun confirmDownload(requestId: Long, allowMobileOnce: Boolean) {
        val pending = downloadIntent?.takeIf { it.id == requestId && it.owner === current() } ?: return
        val estimate = mutable.value.downloadPrompt?.takeIf { it.id == requestId }?.estimate ?: return
        if (!estimate.hasEnoughSpace) return
        dismissDownload(requestId)
        offlineAction { enqueueDownloads(pending.songs, allowMobileOnce, pending.owner) }
    }

    fun dismissDownload(requestId: Long) {
        if (mutable.value.downloadPrompt?.id != requestId) return
        cancelPrompt()
        mutable.value = mutable.value.copy(downloadPrompt = null)
    }

    fun pauseDownload(songId: String) = ownedOfflineAction { owner -> pauseDownload(songId, owner) }
    fun retryDownload(songId: String, allowMobileOnce: Boolean) = ownedOfflineAction { owner -> retryDownload(songId, allowMobileOnce, owner) }
    fun cancelDownload(songId: String) = ownedOfflineAction { owner -> cancelDownload(songId, owner) }
    fun deleteDownload(songId: String) = ownedOfflineAction { owner -> deleteDownload(songId, owner) }
    fun retryOfflineLyrics() = ownedOfflineAction { owner -> retryLyricsQueue(owner) }
    fun setAudioCachePolicy(enabled: Boolean, limitBytes: Long) = offlineAction { setCachePolicy(enabled, limitBytes) }
    fun clearAudioCache() = ownedOfflineAction { owner -> clearCache(owner) }
    fun clearRetainedDownloads(storageKey: String) = offlineAction {
        if (!clearRetainedDownloads(storageKey)) throw ApiFailure(Failure.STORAGE)
    }

    private fun ownedOfflineAction(action: suspend OfflineMediaRepository.(ActiveConnection) -> Unit) {
        val owner = current() ?: return
        offlineAction { action(owner) }
    }

    private fun offlineAction(action: suspend OfflineMediaRepository.() -> Unit) {
        val media = offlineMedia ?: return
        val ticket = generation()
        mutable.value = mutable.value.copy(offlineNotice = null)
        scope.launch {
            if (ticket != generation()) return@launch
            try { media.action() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket == generation()) mutable.value = mutable.value.copy(offlineNotice = ClientNotice.STORAGE_FAILED)
            }
        }
    }
}
