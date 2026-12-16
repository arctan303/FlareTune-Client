package com.arcinks.flaretune.ui

import com.arcinks.flaretune.ui.theme.FlareTokens
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.model.ClientNotice
import java.util.Locale

@Composable
internal fun RestoringScreen(suppressedBySplash: Boolean = false) {
    if (suppressedBySplash) {
        Box(Modifier.fillMaxSize().testTag("restoring"))
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).testTag("restoring"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.ft_restoring), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ConnectionScreen(state: ClientUiState, actions: ClientActions) {
    var url by rememberSaveable(state.instanceUrl, state.addingAccount) {
        mutableStateOf(state.instanceUrl)
    }
    var username by rememberSaveable(state.instanceUrl, state.username, state.addingAccount, state.connectStep) {
        mutableStateOf(state.username)
    }
    var password by remember(state.instanceUrl, state.username, state.addingAccount, state.connectStep) {
        mutableStateOf("")
    }
    var showPassword by remember(state.instanceUrl, state.username, state.addingAccount, state.connectStep) {
        mutableStateOf(false)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    BackHandler(enabled = state.connectStep == ConnectStep.CREDENTIALS && !state.busy) {
        actions.editInstanceAddress()
    }
    BackHandler(enabled = state.connectStep == ConnectStep.INSTANCE && state.addingAccount && !state.busy) {
        actions.cancelAddAccount()
    }
    val activeOrigin = state.instanceUrl.ifBlank { url.trim() }
    var pendingRemoveRestricted by remember { mutableStateOf<com.arcinks.flaretune.data.SavedAccountSummary?>(null) }
    pendingRemoveRestricted?.let { target ->
        RemoveSavedAccountDialog(target, actions) { pendingRemoveRestricted = null }
    }
    val retrySavedAccount = remember(state.savedAccounts, state.addingAccount, activeOrigin, username) {
        if (state.addingAccount) null
        else {
            val normalizedOrigin = runCatching { InstanceAddress.parse(activeOrigin).origin }
                .getOrElse { activeOrigin.trim().trimEnd('/') }
            val trimmedUsername = username.trim()
            state.savedAccounts.firstOrNull { acc ->
                !acc.needsReauth &&
                    acc.origin.equals(normalizedOrigin, ignoreCase = true) &&
                    acc.username == trimmedUsername
            }
        }
    }
    val canCheckInstance = url.isNotBlank() && !state.busy
    val checkInstance = {
        if (canCheckInstance) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            actions.checkInstance(url.trim())
        }
    }
    val canSubmitLogin = activeOrigin.isNotBlank() && username.isNotBlank() &&
        (password.isNotEmpty() || retrySavedAccount != null) && !state.busy
    val submitLogin = {
        if (canSubmitLogin) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            val submitted = password
            password = ""
            if (submitted.isEmpty() && retrySavedAccount != null) {
                actions.switchAccount(retrySavedAccount.accountKey)
            } else {
                actions.login(activeOrigin, username.trim(), submitted)
            }
        }
    }
    val titleRes = if (state.addingAccount) R.string.ft_add_account else R.string.ft_connect_title
    val subtitleRes = when {
        state.connectStep == ConnectStep.INSTANCE && state.addingAccount -> R.string.ft_add_account_instance_subtitle
        state.connectStep == ConnectStep.INSTANCE -> R.string.ft_connect_instance_subtitle
        state.addingAccount -> R.string.ft_add_account_subtitle
        else -> R.string.ft_connect_subtitle
    }

    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val imeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val isTabletWide = maxWidth >= 720.dp && (maxHeight + imeBottomDp) >= 440.dp
        if (isTabletWide) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 36.dp, vertical = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.widthIn(max = 1000.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ConnectionBrandHeroPane(
                        username = if (state.connectStep == ConnectStep.CREDENTIALS) username else "",
                        titleRes = titleRes,
                        subtitleRes = subtitleRes,
                        addingAccount = state.addingAccount,
                        busy = state.busy,
                        onCancelAddAccount = actions::cancelAddAccount,
                        modifier = Modifier.weight(1f),
                    )
                    ConnectionFormCard(
                        url = url,
                        onUrlChange = { url = it },
                        username = username,
                        onUsernameChange = { username = it },
                        password = password,
                        onPasswordChange = { password = it },
                        showPassword = showPassword,
                        onTogglePassword = { showPassword = !showPassword },
                        state = state,
                        canCheckInstance = canCheckInstance,
                        onCheckInstance = checkInstance,
                        canSubmitLogin = canSubmitLogin,
                        onSubmitLogin = submitLogin,
                        actions = actions,
                        onRemoveRestricted = { pendingRemoveRestricted = it },
                        contentPadding = 24.dp,
                        modifier = Modifier.widthIn(min = 360.dp, max = 440.dp).weight(1f, fill = false),
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                ) {
                    if (state.addingAccount) {
                        ConnectionCancelRow(busy = state.busy, onCancel = actions::cancelAddAccount)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LoginAvatarBadge(
                            username = if (state.connectStep == ConnectStep.CREDENTIALS) username else "",
                            busy = state.busy,
                            size = 56.dp,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(titleRes),
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                    }
                    AnimatedContent(
                        targetState = subtitleRes,
                        transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                        label = "connect_compact_subtitle",
                    ) { res ->
                        Text(
                            stringResource(res),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp, bottom = 20.dp),
                        )
                    }
                    ConnectionFormCard(
                        url = url,
                        onUrlChange = { url = it },
                        username = username,
                        onUsernameChange = { username = it },
                        password = password,
                        onPasswordChange = { password = it },
                        showPassword = showPassword,
                        onTogglePassword = { showPassword = !showPassword },
                        state = state,
                        canCheckInstance = canCheckInstance,
                        onCheckInstance = checkInstance,
                        canSubmitLogin = canSubmitLogin,
                        onSubmitLogin = submitLogin,
                        actions = actions,
                        onRemoveRestricted = { pendingRemoveRestricted = it },
                        contentPadding = 20.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionCancelRow(busy: Boolean, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onCancel,
            enabled = !busy,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier.heightIn(min = 48.dp).testTag("connect_cancel"),
        ) {
            Icon(ClientIcons.ChevronLeft, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.ft_cancel))
        }
    }
}

@Composable
private fun ConnectionBrandHeroPane(
    username: String,
    titleRes: Int,
    subtitleRes: Int,
    addingAccount: Boolean,
    busy: Boolean,
    onCancelAddAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (addingAccount) {
                ConnectionCancelRow(busy = busy, onCancel = onCancelAddAccount)
            }
            LoginAvatarBadge(
                username = username,
                busy = busy,
                size = 76.dp,
            )
            Spacer(Modifier.height(22.dp))
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(titleRes),
                style = MaterialTheme.typography.headlineLarge,
            )
            Spacer(Modifier.height(10.dp))
            AnimatedContent(
                targetState = subtitleRes,
                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                label = "connect_wide_subtitle",
            ) { res ->
                Text(
                    stringResource(res),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 380.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectionFormCard(
    url: String,
    onUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    showPassword: Boolean,
    onTogglePassword: () -> Unit,
    state: ClientUiState,
    canCheckInstance: Boolean,
    onCheckInstance: () -> Unit,
    canSubmitLogin: Boolean,
    onSubmitLogin: () -> Unit,
    actions: ClientActions,
    onRemoveRestricted: (com.arcinks.flaretune.data.SavedAccountSummary) -> Unit,
    contentPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
        val forwardSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
        AnimatedContent(
            targetState = state.connectStep,
            transitionSpec = {
                val forward = targetState == ConnectStep.CREDENTIALS
                val dir = if (forward) forwardSign else -forwardSign
                (fadeIn(FlareMotion.standardTween()) + slideInHorizontally(FlareMotion.pageEnterOffsetTween()) { full ->
                    dir * (full / 4)
                }) togetherWith (fadeOut(FlareMotion.fastTween()) + slideOutHorizontally(FlareMotion.pageExitOffsetTween()) { full ->
                    -dir * (full / 4)
                })
            },
            label = "connection_step_transition",
        ) { step ->
            Column(modifier = Modifier.fillMaxWidth().padding(contentPadding)) {
                if (step == ConnectStep.INSTANCE) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = onUrlChange,
                        enabled = !state.busy,
                        label = { Text(stringResource(R.string.ft_instance_address)) },
                        placeholder = { Text("https://music.example.com") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { onCheckInstance() }),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("connect_url"),
                    )
                    AnimatedVisibility(
                        visible = state.notice != null,
                        enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                    ) {
                        state.notice?.let { Notice(it, Modifier.padding(top = 14.dp)) }
                    }
                    state.restrictedAccount?.let { restricted ->
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { onRemoveRestricted(restricted) },
                            enabled = !state.busy,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("connect_remove_restricted_account"),
                        ) {
                            Text(stringResource(R.string.ft_remove_account))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = onCheckInstance,
                        enabled = canCheckInstance,
                        shape = RoundedCornerShape(12.dp),
                        colors = FlareTokens.primaryActionButtonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("connect_check"),
                    ) {
                        AnimatedVisibility(
                            visible = state.busy,
                            enter = fadeIn(FlareMotion.fastTween()),
                            exit = fadeOut(FlareMotion.fastTween()),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFFFAFAFA))
                                Spacer(Modifier.width(12.dp))
                            }
                        }
                        Text(stringResource(if (state.busy) R.string.ft_checking_instance else R.string.ft_check_and_continue))
                    }
                    val switchableAccounts = remember(state.savedAccounts) {
                        state.savedAccounts.filter { !it.needsReauth || !it.active }
                    }
                    if (!state.addingAccount && switchableAccounts.isNotEmpty()) {
                        Spacer(Modifier.height(22.dp))
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        Spacer(Modifier.height(14.dp))
                        Text(
                            stringResource(R.string.ft_saved_accounts),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        Column(
                            Modifier.fillMaxWidth().testTag("connect_saved_accounts"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            switchableAccounts.forEach { acc ->
                                val name = acc.displayName.ifBlank { acc.username }
                                Surface(
                                    onClick = { if (!state.busy) actions.switchAccount(acc.accountKey) },
                                    enabled = !state.busy,
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("connect_saved_${acc.accountKey}"),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier.size(34.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                name.take(1).uppercase(Locale.ROOT),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                name,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val host = formatAccountOriginHost(acc.origin)
                                            Text(
                                                if (host.isNotBlank()) "@${acc.username} · $host" else "@${acc.username}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (acc.isDeleted || acc.isDisabled || acc.needsReauth) {
                                            val statusRes = when {
                                                acc.isDeleted -> R.string.ft_account_deleted
                                                acc.isDisabled -> R.string.ft_account_disabled
                                                else -> R.string.ft_account_reauth_required
                                            }
                                            Text(
                                                stringResource(statusRes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        } else {
                                            Text(
                                                stringResource(R.string.ft_switch_account),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val displayedOrigin = state.instanceUrl.ifBlank { url.trim() }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth().testTag("connect_instance_bar"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(
                                    text = formatAccountOriginHost(displayedOrigin).ifBlank { displayedOrigin },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.ft_instance_ready_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            TextButton(
                                onClick = actions::editInstanceAddress,
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("connect_change_instance"),
                            ) {
                                Text(stringResource(R.string.ft_change_instance))
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = username,
                        onValueChange = onUsernameChange,
                        enabled = !state.busy,
                        label = { Text(stringResource(R.string.ft_username)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("connect_username"),
                    )
                    Spacer(Modifier.height(12.dp))
                    SecretField(
                        value = password,
                        onChange = onPasswordChange,
                        label = stringResource(R.string.ft_password),
                        enabled = !state.busy,
                        shown = showPassword,
                        toggle = onTogglePassword,
                        modifier = Modifier.testTag("connect_password"),
                        imeAction = ImeAction.Go,
                        keyboardActions = KeyboardActions(onGo = { onSubmitLogin() }),
                    )
                    AnimatedVisibility(
                        visible = state.notice != null,
                        enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                    ) {
                        state.notice?.let { Notice(it, Modifier.padding(top = 14.dp)) }
                    }
                    state.restrictedAccount?.let { restricted ->
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { onRemoveRestricted(restricted) },
                            enabled = !state.busy,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("connect_remove_restricted_account"),
                        ) {
                            Text(stringResource(R.string.ft_remove_account))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = onSubmitLogin,
                        enabled = canSubmitLogin,
                        shape = RoundedCornerShape(12.dp),
                        colors = FlareTokens.primaryActionButtonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("connect_submit"),
                    ) {
                        AnimatedVisibility(
                            visible = state.busy,
                            enter = fadeIn(FlareMotion.fastTween()),
                            exit = fadeOut(FlareMotion.fastTween()),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFFFAFAFA))
                                Spacer(Modifier.width(12.dp))
                            }
                        }
                        Text(stringResource(if (state.busy) R.string.ft_connecting else R.string.ft_sign_in_action))
                    }
                    if (state.googleStatusProbeFailed) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Notice(ClientNotice.GOOGLE_UNAVAILABLE, Modifier.weight(1f))
                            TextButton(
                                onClick = actions::retryGoogleStatus,
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("connect_google_retry"),
                            ) { Text(stringResource(R.string.ft_retry)) }
                        }
                    }
                    if (state.googleLoginEnabled) {
                        Spacer(Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = FlareTokens.dividerColor(),
                            )
                            Text(
                                stringResource(R.string.ft_or_divider),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = FlareTokens.dividerColor(),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        if (state.googleNativeLoginEnabled) {
                            OutlinedButton(
                                onClick = actions::startGoogleLogin,
                                enabled = !state.busy,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("connect_google"),
                            ) {
                                GoogleBrandMark(modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.ft_continue_with_google))
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.ft_google_server_upgrade_needed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().testTag("connect_google_upgrade_hint"),
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun GoogleBrandMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.21f
        val inset = strokeWidth / 2f
        val arcSize = androidx.compose.ui.geometry.Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        // Red top arc
        drawArc(
            color = Color(0xFFEA4335),
            startAngle = -140f,
            sweepAngle = 105f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Butt),
        )
        // Yellow left arc
        drawArc(
            color = Color(0xFFFBBC05),
            startAngle = 140f,
            sweepAngle = 80f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Butt),
        )
        // Green bottom arc
        drawArc(
            color = Color(0xFF34A853),
            startAngle = 35f,
            sweepAngle = 105f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Butt),
        )
        // Blue right-bottom arc + horizontal bar
        drawArc(
            color = Color(0xFF4285F4),
            startAngle = -5f,
            sweepAngle = 45f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Butt),
        )
        val midY = size.height * 0.5f
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.52f, midY),
            end = Offset(size.width - inset * 0.3f, midY),
            strokeWidth = strokeWidth,
        )
    }
}

@Composable
internal fun PasswordScreen(state: ClientUiState, actions: ClientActions) {
    var current by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var mismatch by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        if (!state.busy && current.isNotEmpty() && replacement.isNotEmpty() && confirmation.isNotEmpty()) {
            mismatch = replacement != confirmation
            if (!mismatch) {
                keyboard?.hide()
                val old = current
                val new = replacement
                current = ""; replacement = ""; confirmation = ""
                actions.changePassword(old, new)
            }
        }
    }
    FormPage {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.ft_change_title), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(R.string.ft_change_subtitle), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
        )
        SecretField(current, { current = it }, stringResource(R.string.ft_current_password), !state.busy, show, { show = !show }, Modifier.testTag("change_current"))
        Spacer(Modifier.height(12.dp))
        SecretField(replacement, { replacement = it; mismatch = false }, stringResource(R.string.ft_new_password), !state.busy, show, { show = !show }, Modifier.testTag("change_new"))
        Spacer(Modifier.height(12.dp))
        SecretField(
            confirmation, { confirmation = it; mismatch = false }, stringResource(R.string.ft_confirm_password),
            !state.busy, show, { show = !show }, Modifier.testTag("change_confirm"),
            imeAction = ImeAction.Done, keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        if (mismatch) {
            Text(
                stringResource(R.string.ft_password_mismatch), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        state.notice?.let { Notice(it, Modifier.padding(top = 16.dp)) }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = submit,
            enabled = !state.busy && current.isNotEmpty() && replacement.isNotEmpty() && confirmation.isNotEmpty(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("change_submit"),
        ) {
            if (state.busy) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(12.dp)) }
            Text(stringResource(R.string.ft_change_action))
        }
        TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant), onClick = actions::logout, enabled = !state.busy, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ft_sign_out))
        }
    }
}

@Composable
private fun FormPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            content = content,
        )
    }
}

@Composable
internal fun SecretField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    shown: Boolean,
    toggle: () -> Unit,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Next,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, enabled = enabled, label = { Text(label) },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = keyboardActions,
        shape = RoundedCornerShape(14.dp),
        trailingIcon = {
            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant), onClick = toggle, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (shown) R.string.ft_hide_password else R.string.ft_show_password), style = MaterialTheme.typography.labelMedium)
            }
        },
        singleLine = true, modifier = modifier.fillMaxWidth(),
    )
}
