package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.Connections
import com.arcinks.flaretune.data.CoverImageProcessor
import com.arcinks.flaretune.data.SavedAccountSummary
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.ui.ClientUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Handles single-step avatar upload/clear and display-name updates outside the ViewModel god class. */
internal class AccountProfileActions(
    private val mutable: MutableStateFlow<ClientUiState>,
    private val connections: Connections,
    private val coverImageProcessor: CoverImageProcessor?,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val current: () -> ActiveConnection?,
    private val generation: () -> Long,
    private val valid: (Long, ActiveConnection) -> Boolean,
    private val accountSummaries: () -> List<SavedAccountSummary>,
    private val notice: (Exception) -> ClientNotice,
) {
    private var profileRevision = 0L
    private var profileJob: Job? = null

    private data class ProfileUpdate(
        val displayName: String? = null,
        val avatarUrl: String? = null,
        val updateAvatar: Boolean = false,
        val avatarRevision: Long? = null,
    )

    fun cancel() {
        profileRevision++
        profileJob?.cancel()
        profileJob = null
    }

    private fun applyProfileUpdate(update: ProfileUpdate) {
        connections.updateActiveAccountProfile(
            displayName = update.displayName,
            avatarUrl = update.avatarUrl,
            updateAvatar = update.updateAvatar,
            avatarRevision = update.avatarRevision,
        )
        val currentUi = mutable.value
        mutable.value = currentUi.copy(
            accountName = update.displayName ?: currentUi.accountName,
            avatarUrl = if (update.updateAvatar) update.avatarUrl else currentUi.avatarUrl,
            avatarRevision = update.avatarRevision ?: currentUi.avatarRevision,
            profileBusy = false,
            profileNotice = null,
            savedAccounts = accountSummaries(),
        )
    }

    private fun mutateProfile(operation: suspend (ActiveConnection) -> ProfileUpdate) {
        val connection = current() ?: return
        if (mutable.value.profileBusy) return
        val ticket = generation()
        val revision = ++profileRevision
        mutable.value = mutable.value.copy(profileBusy = true, profileNotice = null)
        profileJob?.cancel()
        profileJob = scope.launch {
            try {
                val update = withContext(ioDispatcher) { operation(connection) }
                if (!valid(ticket, connection) || revision != profileRevision) return@launch
                applyProfileUpdate(update)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == profileRevision) {
                    mutable.value = mutable.value.copy(profileBusy = false, profileNotice = notice(error))
                }
            }
        }
    }

    fun dismissProfileNotice() {
        if (!mutable.value.profileBusy) {
            mutable.value = mutable.value.copy(profileNotice = null)
        }
    }

    fun updateDisplayName(displayName: String) {
        mutateProfile { connection ->
            val updated = connection.api.updateDisplayName(displayName.trim())
            ProfileUpdate(displayName = updated.displayName)
        }
    }

    fun setAccountAvatar(sourceUri: String) {
        val processor = coverImageProcessor ?: return
        val ticket = generation()
        mutateProfile { connection ->
            val bytes = processor.prepareAvatar(sourceUri)
            currentCoroutineContext().ensureActive()
            if (!valid(ticket, connection)) throw CancellationException()
            val updated = connection.api.uploadAvatar(bytes)
            ProfileUpdate(avatarUrl = updated.url, updateAvatar = true, avatarRevision = updated.revision)
        }
    }

    fun clearAccountAvatar() {
        mutateProfile { connection ->
            val updated = connection.api.clearAvatar()
            ProfileUpdate(avatarUrl = updated.url, updateAvatar = true, avatarRevision = updated.revision)
        }
    }
}
