package com.yawave.app.ui

import androidx.compose.foundation.background
import com.yawave.app.ui.i18n.LocalStrings
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaSpinner
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.auth.AuthUiState
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun LoginScreen(
    state: AuthUiState.LoggedOut,
    onStartDeviceFlow: () -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onOpenVerificationUrl: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val cardShape = RoundedCornerShape(sizes.radiusSizeXl)
    val pillShape = RoundedCornerShape(sizes.radiusSizeXxxl)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledBasic)
            .safeDrawingPadding()
            .padding(sizes.spacerSizeXxl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.backgroundColorPrimaryEnabledContent)
                .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
                .padding(sizes.spacerSizeXxxl),
            verticalArrangement = Arrangement.spacedBy(sizes.spacerSizeL),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(sizes.spacerSizeM),
            ) {
                YaIcon(
                    icon = YaIconId.LogoMark,
                    size = 32.dp,
                    tint = colors.controlsColorPrimaryDefaultEnabled,
                )
                Text(
                    text = "YaWave",
                    fontFamily = typo.headlineFontFamily,
                    fontSize = typo.fontSizeHeadlineL,
                    lineHeight = typo.fontLineHeightHeadlineL,
                    fontWeight = FontWeight.Bold,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }

            Text(
                text = strings.authSubtitle,
                fontSize = typo.fontSizeLabelM,
                lineHeight = typo.fontLineHeightLabelM,
                color = colors.controlsColorPrimaryTextEnabled,
            )

            if (state.deviceCode != null) {
                DeviceCodeBlock(
                    deviceCode = state.deviceCode,
                    onOpenUrl = { onOpenVerificationUrl(state.deviceCode.url) },
                    onCancel = onCancelDeviceFlow,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(pillShape)
                        .background(
                            if (state.isLoading) {
                                colors.controlsColorPrimaryDefaultDisabled
                            } else {
                                colors.controlsColorPrimaryDefaultEnabled
                            },
                        )
                        .then(if (!state.isLoading) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                        .clickable(enabled = !state.isLoading, onClick = onStartDeviceFlow),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isLoading) {
                        YaSpinner(
                            size = 20.dp,
                            strokeWidth = 2.dp,
                            color = colors.controlsColorPrimaryOnDefaultEnabled,
                        )
                    } else {
                        Text(
                            text = strings.authButton,
                            fontSize = typo.fontSizeLabelL,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.controlsColorPrimaryOnDefaultEnabled,
                        )
                    }
                }
            }

            if (state.error != null) {
                Text(
                    text = state.error,
                    fontSize = typo.fontSizeLabelS,
                    lineHeight = typo.fontLineHeightLabelS,
                    color = colors.messageColorErrorTextEnabled,
                )
            }
        }
    }
}

@Composable
private fun DeviceCodeBlock(
    deviceCode: DeviceCodeResponse,
    onOpenUrl: () -> Unit,
    onCancel: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val codeBoxShape = RoundedCornerShape(sizes.radiusSizeL)
    val pillShape = RoundedCornerShape(sizes.radiusSizeXxxl)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(sizes.spacerSizeM),
    ) {
        Text(
            text = strings.authEnterCodeAt(deviceCode.url),
            fontSize = typo.fontSizeLabelM,
            color = colors.controlsColorPrimaryTextEnabled,
            textAlign = TextAlign.Center,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(codeBoxShape)
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, codeBoxShape)
                .padding(vertical = sizes.spacerSizeL, horizontal = sizes.spacerSizeXl),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = deviceCode.userCode,
                fontFamily = typo.headlineFontFamily,
                fontSize = typo.fontSizeHeadlineXl,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
                color = colors.controlsColorPrimaryDefaultEnabled,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sizes.spacerSizeS),
        ) {
            YaSpinner(
                size = 16.dp,
                strokeWidth = 2.dp,
                color = colors.controlsColorPrimaryDefaultEnabled,
            )
            Text(
                text = strings.authWaitingBrowser,
                fontSize = typo.fontSizeLabelS,
                color = colors.controlsColorPrimaryTextEnabled,
            )
        }

        Spacer(modifier = Modifier.height(sizes.spacerSizeXxxs))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(pillShape)
                .background(colors.controlsColorSecondaryDefaultEnabled)
                .border(1.dp, colors.outlineColorPrimaryDisabled, pillShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onOpenUrl),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = strings.authOpenUrl(deviceCode.url),
                fontSize = typo.fontSizeLabelM,
                fontWeight = FontWeight.Medium,
                color = colors.controlsColorPrimaryTextEnabledVariant,
            )
        }

        Box(
            modifier = Modifier
                .clip(pillShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onCancel)
                .padding(horizontal = sizes.spacerSizeL, vertical = sizes.spacerSizeXs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = strings.cancel,
                fontSize = typo.fontSizeLabelM,
                color = colors.controlsColorPrimaryTextEnabled,
            )
        }
    }
}

@Composable
fun ProfileScreen(
    status: AccountStatusResult,
    platformName: String,
    onLogout: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val account = status.account
    val hasPlus = status.plus?.hasPlus == true
    val cardShape = RoundedCornerShape(sizes.radiusSizeXl)
    val pillShape = RoundedCornerShape(sizes.radiusSizeXxxl)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledBasic)
            .safeDrawingPadding()
            .padding(sizes.spacerSizeXxl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.backgroundColorPrimaryEnabledContent)
                .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
                .padding(sizes.spacerSizeXxxl),
            verticalArrangement = Arrangement.spacedBy(sizes.spacerSizeM),
        ) {
            Text(
                text = "YaWave",
                fontFamily = typo.headlineFontFamily,
                fontSize = typo.fontSizeHeadlineM,
                fontWeight = FontWeight.Bold,
                color = colors.controlsColorPrimaryDefaultEnabled,
            )
            YaDivider(color = colors.outlineColorPrimaryDisabled)
            Text(
                text = account?.bestName ?: strings.userFallback,
                fontSize = typo.fontSizeHeadlineXs,
                fontWeight = FontWeight.SemiBold,
                color = colors.controlsColorPrimaryTextEnabledVariant,
            )
            if (!account?.login.isNullOrBlank()) {
                Text(
                    text = "@${account.login}  •  UID: ${account.uid}",
                    fontSize = typo.fontSizeLabelS,
                    color = colors.controlsColorPrimaryTextEnabled,
                )
            }
            Text(
                text = strings.authPlatform(platformName),
                fontSize = typo.fontSizeLabelXs,
                color = colors.controlsColorPrimaryTextDisabled,
            )
            Spacer(modifier = Modifier.height(sizes.spacerSizeXs))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(pillShape)
                    .background(colors.controlsColorSecondaryDefaultEnabled)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, pillShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onLogout),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = strings.logout,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }
        }
    }
}
