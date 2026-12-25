package com.yawave.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.auth.AuthUiState
import com.yawave.app.getPlatform
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.components.QrCodeMatrix
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaWaveLogoMark
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.screens.OriginalWaveVibeCanvas
import com.yawave.app.ui.shell.LocalSplashVisible
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.VibePalette
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun LoginScreen(
    state: AuthUiState.LoggedOut,
    onStartDeviceFlow: () -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onOpenVerificationUrl: (String) -> Unit,
    showQrCode: Boolean = remember { getPlatform().isDesktop },
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val isWinter = YaWaveTheme.isNewYearTheme
    val cardShape = RoundedCornerShape(sizes.radiusSizeXl)
    val pillShape = RoundedCornerShape(sizes.radiusSizeXxxl)
    val accentColor = colors.controlsColorPrimaryDefaultEnabled
    val waveAccentRgb = remember(accentColor) {
        RgbColor(
            r = (accentColor.red * 255f).toInt().coerceIn(0, 255),
            g = (accentColor.green * 255f).toInt().coerceIn(0, 255),
            b = (accentColor.blue * 255f).toInt().coerceIn(0, 255),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                when {
                    isWinter && isDark -> Color(0xFF050B14)
                    isWinter -> Color(0xFFEEF6FC)
                    isDark -> Color(0xFF07070B)
                    else -> colors.backgroundColorPrimaryEnabledBasic
                },
            ),
    ) {
        // Edge-to-edge ambient wave background (Desktop + Mobile)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = when {
                            isWinter && isDark -> listOf(
                                Color(0xFF050B14),
                                Color(0xFF0A1A2E),
                                Color(0xFF040911),
                            )
                            isWinter -> listOf(
                                Color(0xFFD9EEFF),
                                Color(0xFFEEF6FC),
                                Color(0xFFE1F0FB),
                            )
                            isDark -> listOf(
                                accentColor.copy(alpha = 0.24f),
                                Color(0xFF0A0912),
                                Color(0xFF050508),
                            )
                            else -> listOf(
                                accentColor.copy(alpha = 0.18f),
                                colors.backgroundColorPrimaryEnabledBasic,
                                accentColor.copy(alpha = 0.10f),
                            )
                        },
                    ),
                ),
        )
        OriginalWaveVibeCanvas(
            accentRgb = waveAccentRgb,
            isPlaying = true,
            likePulseCount = 0,
            beatSharpnessPercent = 25,
            beatReactive = false,
            centerXFraction = 0.5f,
            centerYFraction = 0.48f,
            paletteOverride = if (isWinter) VibePalette.winterFromRgb(waveAccentRgb) else null,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isDark) 0.72f else 0.42f),
        )
        // Soft vignette overlay for legibility on both desktop and mobile
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (isDark) {
                            listOf(
                                Color.Black.copy(alpha = 0.22f),
                                Color.Black.copy(alpha = 0.36f),
                                Color.Black.copy(alpha = 0.58f),
                            )
                        } else {
                            listOf(
                                Color.White.copy(alpha = 0.18f),
                                Color.White.copy(alpha = 0.28f),
                                Color.White.copy(alpha = 0.45f),
                            )
                        },
                    ),
                ),
        )

        if (isWinter) {
            WinterSnowOverlay(
                active = !LocalSplashVisible.current,
                darkTheme = isDark,
                flakeCount = 38,
                alphaScale = if (isDark) 0.82f else 0.72f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(sizes.spacerSizeXxl),
            contentAlignment = Alignment.Center,
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.backgroundColorPrimaryEnabledContent.copy(alpha = if (isDark) 0.86f else 0.92f))
                .border(1.dp, colors.outlineColorPrimaryDisabled.copy(alpha = 0.85f), cardShape)
                .verticalScroll(rememberScrollState())
                .padding(sizes.spacerSizeXxxl),
            verticalArrangement = Arrangement.spacedBy(sizes.spacerSizeL),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(sizes.spacerSizeM),
            ) {
                YaWaveLogoMark(
                    size = 34.dp,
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
                    showQrCode = showQrCode,
                    onOpenUrl = { onOpenVerificationUrl(state.deviceCode.urlWithCode) },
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
}

@Composable
private fun DeviceCodeBlock(
    deviceCode: DeviceCodeResponse,
    showQrCode: Boolean,
    onOpenUrl: () -> Unit,
    onCancel: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val codeBoxShape = RoundedCornerShape(sizes.radiusSizeL)
    val pillShape = RoundedCornerShape(sizes.radiusSizeXxxl)
    val qrUrl = deviceCode.urlWithCode
    val qrMatrix = remember(showQrCode, qrUrl) {
        if (showQrCode) QrCodeMatrix.encode(qrUrl) else null
    }

    val codeInteraction = remember { MutableInteractionSource() }
    val codeHovered by codeInteraction.collectIsHoveredAsState()
    var copied by remember(deviceCode.userCode) { mutableStateOf(false) }
    var copyNonce by remember(deviceCode.userCode) { mutableIntStateOf(0) }
    LaunchedEffect(deviceCode.userCode) {
        if (deviceCode.userCode.isNotBlank()) {
            clipboard.setText(AnnotatedString(deviceCode.userCode))
            copyNonce++
        }
    }
    LaunchedEffect(copyNonce) {
        if (copyNonce > 0) {
            copied = true
            delay(2_000L)
            copied = false
        }
    }

    val initialSeconds = minOf(deviceCode.expiresIn.coerceAtLeast(1), 300)
    var remainingSec by remember(deviceCode.deviceCode) { mutableIntStateOf(initialSeconds) }
    LaunchedEffect(deviceCode.deviceCode) {
        remainingSec = initialSeconds
        while (remainingSec > 0) {
            delay(1_000L)
            remainingSec = (remainingSec - 1).coerceAtLeast(0)
        }
    }
    val mm = remainingSec / 60
    val ss = remainingSec % 60
    val formattedTimer = "$mm:${ss.toString().padStart(2, '0')}"

    val codeBorderColor by animateColorAsState(
        targetValue = when {
            copied -> colors.controlsColorPrimaryDefaultEnabled
            codeHovered -> colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.6f)
            else -> colors.outlineColorPrimaryDisabled
        },
        animationSpec = tween(160),
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(sizes.spacerSizeM),
    ) {
        if (qrMatrix != null) {
            DeviceQrCodeCard(
                matrix = qrMatrix,
                modifier = Modifier.size(168.dp),
            )
            Text(
                text = strings.authScanQrHint,
                fontSize = typo.fontSizeLabelS,
                color = colors.controlsColorPrimaryTextEnabled,
                textAlign = TextAlign.Center,
            )
        }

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
                .background(
                    if (codeHovered) colors.controlsColorSecondaryDefaultHovered
                    else colors.backgroundColorPrimaryEnabledPopover,
                )
                .border(1.dp, codeBorderColor, codeBoxShape)
                .hoverable(codeInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = codeInteraction,
                    indication = null,
                    onClick = {
                        clipboard.setText(AnnotatedString(deviceCode.userCode))
                        copyNonce++
                    },
                )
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

        Text(
            text = if (copied) strings.authCodeCopied else strings.authCodeValidFor(formattedTimer),
            fontSize = typo.fontSizeLabelS,
            color = if (copied) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabled,
            textAlign = TextAlign.Center,
        )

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
                .clickable(
                    onClick = {
                        if (deviceCode.userCode.isNotBlank()) {
                            clipboard.setText(AnnotatedString(deviceCode.userCode))
                            copyNonce++
                        }
                        onOpenUrl()
                    },
                ),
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
private fun DeviceQrCodeCard(
    matrix: QrCodeMatrix,
    modifier: Modifier = Modifier,
) {
    val sizes = YaWaveTheme.sizes
    val colors = YaWaveTheme.colors
    val cardShape = RoundedCornerShape(sizes.radiusSizeL)
    val quietZoneModules = 4
    val totalModules = matrix.size + quietZoneModules * 2
    Box(
        modifier = modifier
            .clip(cardShape)
            .background(Color.White)
            .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val side = minOf(size.width, size.height)
            val offsetX = (size.width - side) / 2f
            val offsetY = (size.height - side) / 2f
            val cellSize = side / totalModules.toFloat()
            val moduleColor = Color(0xFF111111)
            for (y in 0 until matrix.size) {
                var x = 0
                while (x < matrix.size) {
                    if (!matrix[x, y]) {
                        x++
                        continue
                    }
                    val startX = x
                    while (x < matrix.size && matrix[x, y]) {
                        x++
                    }
                    val left = floor(offsetX + (startX + quietZoneModules) * cellSize)
                    val right = ceil(offsetX + (x + quietZoneModules) * cellSize)
                    val top = floor(offsetY + (y + quietZoneModules) * cellSize)
                    val bottom = ceil(offsetY + (y + 1 + quietZoneModules) * cellSize)
                    drawRect(
                        color = moduleColor,
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top),
                    )
                }
            }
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
