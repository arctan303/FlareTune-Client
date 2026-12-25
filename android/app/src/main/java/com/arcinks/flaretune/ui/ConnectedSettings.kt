package com.arcinks.flaretune.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.InstanceAddress
import kotlinx.coroutines.CancellationException

internal suspend fun <T> connectedSettingResult(operation: suspend () -> T): Result<T> = try {
    Result.success(operation())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

@Composable
internal fun ChangeOwnPasswordDialog(state: ClientUiState, actions: ClientActions, onDismiss: () -> Unit) {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<Int?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val editable = !state.busy

    FlareDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        dismissOnBackPress = !state.busy,
        dismissOnClickOutside = !state.busy,
    ) { dismiss ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("change_own_password_dialog"),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.ft_settings_change_password), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.ft_settings_change_password_effect),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecretField(
                    oldPassword, { oldPassword = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_current_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_current_password"),
                )
                SecretField(
                    newPassword, { newPassword = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_new_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_new_password"),
                )
                SecretField(
                    confirmation, { confirmation = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_confirm_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_password_confirmation"),
                )
                validationError?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (submitted && !state.busy) state.notice?.let { Notice(it) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { dismiss(onDismiss) }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.ft_cancel))
                    }
                    Button(
                        onClick = {
                            submitted = false
                            validationError = when {
                                newPassword.codePointCount(0, newPassword.length) < 8 ||
                                    newPassword.toByteArray(Charsets.UTF_8).size > 1024 ->
                                    R.string.ft_settings_password_length
                                newPassword == oldPassword -> R.string.ft_settings_password_reused
                                newPassword != confirmation -> R.string.ft_password_mismatch
                                else -> null
                            }
                            if (validationError == null) {
                                keyboard?.hide()
                                val old = oldPassword
                                val replacement = newPassword
                                oldPassword = ""
                                newPassword = ""
                                confirmation = ""
                                shown = false
                                submitted = true
                                actions.changePassword(old, replacement)
                            }
                        },
                        enabled = editable && oldPassword.isNotEmpty() && newPassword.isNotEmpty() && confirmation.isNotEmpty(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_submit_password"),
                    ) {
                        Text(stringResource(if (state.busy) R.string.ft_settings_working else R.string.ft_change_action))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsWebRow(state: ClientUiState, path: String, label: Int, tag: String) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val url = remember(state.instanceUrl, path) {
        if (state.instanceUrl.isBlank()) null else runCatching {
            InstanceAddress.parse(state.instanceUrl).endpoint(path).toString()
        }.getOrNull()
    }
    var failed by remember(url) { mutableStateOf(false) }
    SettingsActionRow(
        icon = ClientIcons.Globe,
        title = stringResource(label),
        titleMaxLines = 2,
        enabled = url != null,
        tag = tag,
        onClick = {
            if (url != null) failed = runCatching {
                try {
                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
                } catch (_: ActivityNotFoundException) {
                    uriHandler.openUri(url)
                }
            }.isFailure
        },
    )
    if (failed) Text(stringResource(R.string.ft_notice_request_failed), color = MaterialTheme.colorScheme.error)
}
