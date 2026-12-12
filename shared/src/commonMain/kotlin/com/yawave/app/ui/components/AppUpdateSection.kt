package com.yawave.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.AppBuildInfo
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.update.AppUpdateManager
import com.yawave.app.update.PlatformUpdateInstaller
import com.yawave.app.update.UpdateUiState
import com.yawave.app.update.progressPercent
import com.yawave.app.update.shouldShowUpdateBanner
import com.yawave.app.update.updateInfoOrNull
import io.ktor.client.HttpClient

/**
 * Formats a concise single-line summary of the current [UpdateUiState] for settings rows.
 */
fun UpdateUiState.summaryText(strings: AppStrings): String = when (this) {
    UpdateUiState.Idle -> "v${AppBuildInfo.VERSION_NAME}"
    UpdateUiState.Checking -> strings.updateChecking
    UpdateUiState.UpToDate -> "${strings.updateUpToDate} · v${AppBuildInfo.VERSION_NAME}"
    is UpdateUiState.Available -> strings.updateAvailable(info.version)
    is UpdateUiState.Downloading -> strings.updateDownloading(progressPercent())
    is UpdateUiState.Downloaded -> strings.updateDownloadedTo(path)
    is UpdateUiState.PermissionRequired -> strings.updatePermissionRequired
    is UpdateUiState.Error -> strings.updateError(message)
}

/**
 * Self-contained update status and action controls block rendered inside the About modal.
 */
@Composable
fun AppUpdateSection(
    client: HttpClient,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val updateState by AppUpdateManager.state.collectAsState()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = strings.updatesTitle,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = typo.fontSizeLabelM,
            fontWeight = FontWeight.SemiBold,
        )

        when (val st = updateState) {
            UpdateUiState.Idle -> {
                YaPillButton(
                    text = strings.updateCheckAction,
                    primary = false,
                    onClick = { AppUpdateManager.checkForUpdates(client) },
                )
            }
            UpdateUiState.Checking -> {
                Text(
                    text = strings.updateChecking,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelS,
                )
            }
            UpdateUiState.UpToDate -> {
                Text(
                    text = strings.updateUpToDate,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelS,
                )
                YaPillButton(
                    text = strings.updateCheckAction,
                    primary = false,
                    onClick = { AppUpdateManager.checkForUpdates(client) },
                )
            }
            is UpdateUiState.Available -> {
                Text(
                    text = strings.updateAvailable(st.info.version),
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val canDirect = remember(st.info) {
                        PlatformUpdateInstaller.canDirectInstall() && st.info.asset != null
                    }
                    YaPillButton(
                        text = if (canDirect) strings.updateInstallAction else strings.updateOpenRelease,
                        primary = true,
                        onClick = { AppUpdateManager.installUpdate(client, st.info) },
                    )
                    if (canDirect) {
                        YaPillButton(
                            text = strings.updateOpenRelease,
                            primary = false,
                            onClick = { AppUpdateManager.openReleasePage(st.info) },
                        )
                    }
                }
            }
            is UpdateUiState.Downloading -> {
                Text(
                    text = strings.updateDownloading(st.progressPercent()),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelS,
                )
            }
            is UpdateUiState.Downloaded -> {
                Text(
                    text = strings.updateDownloadedTo(st.path),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                )
                YaPillButton(
                    text = strings.updateOpenRelease,
                    primary = false,
                    onClick = { AppUpdateManager.openReleasePage(st.info) },
                )
            }
            is UpdateUiState.PermissionRequired -> {
                Text(
                    text = strings.updatePermissionRequired,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                )
                YaPillButton(
                    text = strings.updateInstallAction,
                    primary = true,
                    onClick = { AppUpdateManager.installUpdate(client, st.info) },
                )
            }
            is UpdateUiState.Error -> {
                Text(
                    text = strings.updateError(st.message),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YaPillButton(
                        text = strings.updateCheckAction,
                        primary = false,
                        onClick = { AppUpdateManager.checkForUpdates(client) },
                    )
                    YaPillButton(
                        text = strings.updateOpenRelease,
                        primary = false,
                        onClick = { AppUpdateManager.openReleasePage() },
                    )
                }
            }
        }
    }
}

/**
 * Floating in-app notification banner shown on launch when a newer app version is available.
 * Tapping the banner triggers the platform update flow via [onActionClick].
 */
@Composable
fun AppUpdateNotificationBanner(
    updateState: UpdateUiState,
    onActionClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(16.dp)

    val title = when (updateState) {
        is UpdateUiState.Available -> strings.updateAvailable(updateState.info.version)
        is UpdateUiState.Downloading -> strings.updateDownloading(updateState.progressPercent())
        is UpdateUiState.Downloaded -> strings.updateAvailable(updateState.info.version)
        is UpdateUiState.PermissionRequired -> strings.updateAvailable(updateState.info.version)
        else -> return
    }
    val subtitle = when (updateState) {
        is UpdateUiState.Available -> strings.updateTapToInstall
        is UpdateUiState.Downloading -> "v${updateState.info.version}"
        is UpdateUiState.Downloaded -> strings.updateDownloadedTo(updateState.path)
        is UpdateUiState.PermissionRequired -> strings.updatePermissionRequired
        else -> ""
    }
    val isActionable = updateState is UpdateUiState.Available ||
        updateState is UpdateUiState.PermissionRequired ||
        updateState is UpdateUiState.Downloaded

    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .shadow(elevation = 12.dp, shape = shape)
            .clip(shape)
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
            .then(
                if (isActionable) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onActionClick)
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.DownloadSmall,
                    size = 18.dp,
                    tint = colors.controlsColorPrimaryOnDefaultEnabled,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelXs,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.CloseSmall,
                    size = 16.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )
            }
        }

        if (updateState is UpdateUiState.Downloading) {
            val progress = updateState.progress
            val animatedProgress by animateFloatAsState(
                targetValue = progress?.coerceIn(0f, 1f) ?: 1f,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                label = "updateBannerProgress",
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(colors.controlsColorSecondaryDefaultEnabled),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .height(3.dp)
                        .background(
                            if (progress != null) {
                                colors.controlsColorPrimaryDefaultEnabled
                            } else {
                                colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.55f)
                            },
                        ),
                )
            }
        }
    }
}

/**
 * Self-contained overlay host for [AppUpdateNotificationBanner].
 * Isolates [AppUpdateManager] state collection so download progress ticks do not recompose the entire shell.
 */
@Composable
fun AppUpdateBannerOverlay(
    client: HttpClient,
    visibleWhen: Boolean,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val updateState by AppUpdateManager.state.collectAsState()
    val dismissedUpdateVersion by AppUpdateManager.dismissedVersion.collectAsState()
    val showUpdateBanner = visibleWhen && updateState.shouldShowUpdateBanner(dismissedUpdateVersion)
    var lastBannerUpdateState by remember { mutableStateOf<UpdateUiState?>(null) }
    if (updateState.updateInfoOrNull != null) {
        lastBannerUpdateState = updateState
    }

    AnimatedVisibility(
        visible = showUpdateBanner,
        enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(260, easing = FastOutSlowInEasing)) { -it },
        exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
            slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -it },
        modifier = modifier
            .statusBarsPadding()
            .padding(
                top = if (narrow) 12.dp else 16.dp,
                start = 16.dp,
                end = 16.dp,
            ),
    ) {
        val renderedState = if (updateState.updateInfoOrNull != null) updateState else lastBannerUpdateState
        if (renderedState != null) {
            AppUpdateNotificationBanner(
                updateState = renderedState,
                onActionClick = {
                    when (renderedState) {
                        is UpdateUiState.Available -> AppUpdateManager.installUpdate(client, renderedState.info)
                        is UpdateUiState.PermissionRequired -> AppUpdateManager.installUpdate(client, renderedState.info)
                        is UpdateUiState.Downloaded -> AppUpdateManager.openReleasePage(renderedState.info)
                        else -> Unit
                    }
                },
                onDismiss = {
                    renderedState.updateInfoOrNull?.let { AppUpdateManager.dismissNotification(it.version) }
                },
            )
        }
    }
}
