package com.yawave.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yawave.app.AppBuildInfo
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.update.AppUpdateManager
import com.yawave.app.update.PlatformUpdateInstaller
import com.yawave.app.update.UpdateUiState
import com.yawave.app.update.progressPercent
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
