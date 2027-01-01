package com.arcinks.flaretune.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.AppLanguage
import com.arcinks.flaretune.data.ServerCompatNotice
import com.arcinks.flaretune.data.ServerVersionDirection
import java.util.Locale

internal fun isChineseAppLanguage(appLanguage: AppLanguage, fallbackLocale: Locale?): Boolean = when (appLanguage) {
    AppLanguage.ZH_CN, AppLanguage.ZH_HANT -> true
    AppLanguage.EN, AppLanguage.JA, AppLanguage.KO -> false
    AppLanguage.SYSTEM -> fallbackLocale?.language.equals("zh", ignoreCase = true)
}

@Composable
internal fun ServerCompatNoticeCard(
    notice: ServerCompatNotice,
    appLanguage: AppLanguage = AppLanguage.SYSTEM,
    onDismiss: () -> Unit,
    onCheckClientUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val fallbackLocale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
    val isZh = isChineseAppLanguage(appLanguage, fallbackLocale)
    val isNewer = notice.direction == ServerVersionDirection.SERVER_NEWER
    val message = if (isNewer) {
        stringResource(R.string.ft_compat_server_newer)
    } else {
        stringResource(R.string.ft_compat_server_older)
    }
    val actionLabel = if (isNewer) {
        stringResource(R.string.ft_settings_check_update_title)
    } else {
        stringResource(R.string.ft_compat_upgrade_server_guide)
    }
    val onAction: () -> Unit = if (isNewer) {
        onCheckClientUpdate
    } else {
        {
            uriHandler.openUri(
                if (isZh) "https://flaretune.arcinks.com/server/versions/"
                else "https://flaretune.arcinks.com/en/server/versions/",
            )
        }
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 1.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .testTag("server_compat_banner")
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                ClientIcons.Info,
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(message, style = MaterialTheme.typography.bodySmall)
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 40.dp).testTag("server_compat_action"),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(40.dp).testTag("server_compat_dismiss"),
            ) {
                Icon(
                    ClientIcons.Close,
                    contentDescription = stringResource(R.string.ft_close),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun LoginClientUpdateFooter(
    state: ClientUiState,
    actions: ClientActions,
    modifier: Modifier = Modifier,
) {
    val statusText = appUpdateStatusSubtitle(state.appUpdate)
    val hasPendingDialogAction = state.appUpdate.availableRelease != null && (
        state.appUpdate.status == AppUpdateStatus.AVAILABLE ||
            state.appUpdate.status == AppUpdateStatus.DOWNLOADING ||
            state.appUpdate.status == AppUpdateStatus.READY_TO_INSTALL ||
            state.appUpdate.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED
        )
    Column(modifier = modifier.fillMaxWidth().testTag("connect_update_footer")) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "FlareTune Android ${state.appUpdate.currentVersion.ifBlank { com.arcinks.flaretune.BuildConfig.VERSION_NAME }}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    if (hasPendingDialogAction) actions.openAppUpdateDialog() else actions.checkForAppUpdate()
                },
                enabled = state.appUpdate.status != AppUpdateStatus.CHECKING,
                modifier = Modifier.heightIn(min = 40.dp).testTag("connect_check_update"),
            ) {
                Text(
                    stringResource(R.string.ft_settings_check_update_title),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (statusText != null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.appUpdate.status == AppUpdateStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).testTag("connect_update_status"),
            )
        }
    }
}
