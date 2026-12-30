package com.yawave.app.sync.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.getPlatform
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.QrCodeEncoder
import com.yawave.app.sync.discovery.hostCapabilities
import com.yawave.app.sync.discovery.openAppSystemSettings
import com.yawave.app.sync.discovery.txtValue
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomNegotiator
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.sync.transport.TransportKind
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
fun SyncRoomScreen(
    store: AppStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by store.state.collectAsState()
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current
    val topOverlay = if (isMobile) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (isMobile) LocalMobileBottomOverlayPadding.current else 0.dp

    if (isMobile) {
        RegisterMobileTopBar(
            enabled = true,
            title = strings.settingsOfflineRoom,
            trailingAction = { iconTint, buttonBg ->
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(buttonBg)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { store.navigate(AppRoute.SettingsDetail(SettingsSection.OfflineRoom)) },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Settings,
                        size = 18.dp,
                        tint = iconTint,
                        contentDescription = strings.offlineRoomOpenSettingsButton,
                    )
                }
            },
        )
    }

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactor by remember(scrollState, topBlurFadePx) {
        derivedStateOf { (scrollState.value / topBlurFadePx).coerceIn(0f, 1f) }
    }
    val canScrollForward by remember(scrollState) {
        derivedStateOf { scrollState.canScrollForward }
    }
    val bottomBlurFactor by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "syncRoomBottomBlurFactor",
    )
    val desktopHeaderHeight = 70.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = desktopHeaderHeight + 20.dp,
                    bottomHeight = 36.dp,
                    topMaxRadius = 20.dp * topBlurFactor,
                    bottomMaxRadius = 18.dp * bottomBlurFactor,
                    enabled = !isMobile && !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                )
                .verticalScroll(scrollState)
                .padding(
                    start = if (isMobile) 16.dp else 24.dp,
                    end = if (isMobile) 16.dp else 24.dp,
                    top = if (isMobile) topOverlay + 12.dp else desktopHeaderHeight + 12.dp,
                    bottom = if (isMobile) bottomOverlay + 32.dp else 32.dp,
                ),
        ) {
            SyncRoomControlsContent(
                store = store,
                uiState = uiState,
                showBluetoothSliderInTelemetry = true,
                showDisabledCard = true,
                modifier = Modifier.then(if (isMobile) Modifier else Modifier.widthIn(max = 680.dp)),
            )
        }

        if (!isMobile) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .drawBehind {
                        if (topBlurFactor > 0.005f) {
                            val extraBottomPx = 18.dp.toPx()
                            val veilHeight = size.height + extraBottomPx
                            val brush = if (lightMode) {
                                Brush.verticalGradient(
                                    0.00f to baseBg.copy(alpha = 0.90f * topBlurFactor),
                                    0.65f to baseBg.copy(alpha = 0.78f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to baseBg.copy(alpha = 0.62f * topBlurFactor),
                                    0.60f to baseBg.copy(alpha = 0.28f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            }
                            drawRect(
                                brush = brush,
                                topLeft = Offset.Zero,
                                size = Size(size.width, veilHeight),
                            )
                        }
                    }
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 14.dp),
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    YaCircleButton(
                        icon = YaIconId.ArrowLeftSmall,
                        onClick = onBack,
                        size = 34.dp,
                        iconSize = 16.dp,
                        contentDescription = strings.back,
                    )
                    Text(
                        text = strings.settingsOfflineRoom,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineL,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    YaCircleButton(
                        icon = YaIconId.Settings,
                        onClick = { store.navigate(AppRoute.SettingsDetail(SettingsSection.OfflineRoom)) },
                        size = 34.dp,
                        iconSize = 18.dp,
                        contentDescription = strings.offlineRoomOpenSettingsButton,
                    )
                }
            }

            if (bottomBlurFactor > 0.005f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                1.00f to baseBg.copy(alpha = (if (lightMode) 0.72f else 0.34f) * bottomBlurFactor),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
internal fun SyncRoomControlsContent(
    store: AppStore,
    modifier: Modifier = Modifier,
    uiState: AppUiState? = null,
    showBluetoothSliderInTelemetry: Boolean = true,
    showDisabledCard: Boolean = false,
) {
    val controller = store.syncRoomController
    val syncState by controller.state.collectAsState()
    val resolvedUiState = uiState ?: store.state.collectAsState().value
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val isMobilePlatform = remember { getPlatform().isMobile }
    val effectiveTransport = effectiveOfflineRoomTransport(
        mode = resolvedUiState.offlineRoomTransportMode,
        isMobile = isMobilePlatform,
    )
    // LocalClipboard requires platform-specific ClipEntry with no commonMain factory.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val compat = syncState.compatibility
    val compatibilityError = if (!compat.isCompatible && compat.incompatibilityReason != null) {
        formatIncompatibilityMessage(compat, strings)
    } else {
        null
    }

    val showBanners = resolvedUiState.offlineRoomEnabled || syncState.isActive || syncState.pendingManualWifi != null

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (showBanners) {
            (compatibilityError ?: syncState.errorMessage)?.let { error ->
                SyncBannerCard(
                    text = error,
                    accentColor = colors.messageColorErrorTextEnabled,
                    onDismiss = if (!syncState.isActive || compatibilityError == null) controller::clearError else null,
                    actionLabel = if (syncState.errorRequiresSettings && compatibilityError == null) {
                        strings.offlineRoomOpenAppSettingsButton
                    } else {
                        null
                    },
                    onAction = if (syncState.errorRequiresSettings && compatibilityError == null) {
                        { openAppSystemSettings() }
                    } else {
                        null
                    },
                )
            }

            syncState.statusMessage?.let { status ->
                SyncBannerCard(
                    text = status,
                    accentColor = colors.controlsColorPrimaryDefaultEnabled,
                )
            }
        }

        when {
            syncState.pendingManualWifi != null -> {
                val pending = syncState.pendingManualWifi!!
                ManualWifiFallbackCard(
                    pending = pending,
                    onCopyText = { value -> clipboard.setText(AnnotatedString(value)) },
                    onContinue = controller::continueAfterManualWifi,
                    onCancel = controller::leaveRoom,
                )
            }

            syncState.isActive -> {
                ActiveStatusCard(
                    state = syncState,
                    hostProximityHint = if (
                        syncState.role == SyncRole.HOST &&
                        isMobilePlatform &&
                        syncState.transportKind != TransportKind.REMOTE_RELAY_WEBSOCKET
                    ) {
                        strings.offlineRoomProximityHostHint
                    } else {
                        null
                    },
                )

                if (syncState.role == SyncRole.HOST && syncState.inviteUri != null) {
                    HostQrInviteCard(
                        inviteUri = syncState.inviteUri!!,
                        wifiQrPayload = syncState.wifiQrPayload,
                        roomPin = syncState.roomPin,
                        remoteJoinCode = syncState.remoteJoinCode,
                        onCopyPin = {
                            syncState.roomPin?.let { pin -> clipboard.setText(AnnotatedString(pin)) }
                        },
                        onCopyJoinCode = {
                            syncState.remoteJoinCode?.let { code -> clipboard.setText(AnnotatedString(code)) }
                        },
                        onCopyLink = { clipboard.setText(AnnotatedString(syncState.inviteUri!!)) },
                    )
                }

                TelemetryCalibrationCard(
                    state = syncState,
                    onBluetoothOffsetChange = store::setOfflineRoomBluetoothOffsetMs,
                    showBluetoothOffsetSlider = showBluetoothSliderInTelemetry,
                )

                YaPillButton(
                    text = "Выйти из комнаты",
                    icon = YaIconId.CloseSmall,
                    onClick = controller::leaveRoom,
                    height = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            !resolvedUiState.offlineRoomEnabled -> {
                if (showDisabledCard) {
                    OfflineRoomDisabledCard(
                        hint = strings.offlineRoomDisabledHint,
                        description = strings.settingsOfflineRoomDesc,
                        buttonLabel = strings.offlineRoomOpenSettingsButton,
                        onOpenSettings = {
                            store.navigate(AppRoute.SettingsDetail(SettingsSection.OfflineRoom))
                        },
                    )
                }
            }

            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    YaPillButton(
                        text = strings.offlineRoomCreateButton,
                        primary = true,
                        height = 42.dp,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val useRemote = effectiveTransport == OfflineRoomTransportMode.REMOTE
                            val useBle = !useRemote &&
                                effectiveTransport == OfflineRoomTransportMode.BLE &&
                                syncState.canUseBle &&
                                isMobilePlatform
                            controller.startHostRoom(
                                preferBleOnly = useBle,
                                preferHotspot = false,
                                preferRemoteRelay = useRemote,
                            )
                        },
                    )
                    YaPillButton(
                        text = strings.offlineRoomJoinButton,
                        primary = false,
                        height = 42.dp,
                        modifier = Modifier.weight(1f),
                        onClick = { store.openModal(ActiveModal.OfflineRoomJoin) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun OfflineRoomJoinOverlayContent(
    store: AppStore,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = store.syncRoomController
    val syncState by controller.state.collectAsState()
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    var remoteCodeInput by rememberSaveable { mutableStateOf("") }
    var inviteInput by rememberSaveable { mutableStateOf("") }
    var endpointInput by rememberSaveable { mutableStateOf("") }
    var tokenInput by rememberSaveable { mutableStateOf("") }
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedNearbyServiceKey by rememberSaveable { mutableStateOf<String?>(null) }
    var nearbyPinInput by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(controller) {
        controller.startNearbyDiscovery()
    }
    DisposableEffect(controller) {
        onDispose {
            controller.cancelPendingPinAuth()
            controller.stopNearbyDiscovery()
        }
    }
    LaunchedEffect(syncState.isActive, syncState.pendingManualWifi) {
        if (syncState.isActive || syncState.pendingManualWifi != null) {
            onDismiss()
        }
    }
    LaunchedEffect(syncState.nearbyHosts, selectedNearbyServiceKey) {
        val activeKey = selectedNearbyServiceKey ?: return@LaunchedEffect
        val stillPresent = syncState.nearbyHosts.any { "${it.serviceName}|${it.host}|${it.port}" == activeKey }
        if (!stillPresent) {
            selectedNearbyServiceKey = null
            nearbyPinInput = ""
        }
    }

    val compat = syncState.compatibility
    val compatibilityError = if (!compat.isCompatible && compat.incompatibilityReason != null) {
        formatIncompatibilityMessage(compat, strings)
    } else {
        null
    }
    val bannerError = compatibilityError ?: syncState.errorMessage

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        bannerError?.let { error ->
            SyncBannerCard(
                text = error,
                accentColor = colors.messageColorErrorTextEnabled,
                onDismiss = controller::clearError,
                actionLabel = if (syncState.errorRequiresSettings && compatibilityError == null) {
                    strings.offlineRoomOpenAppSettingsButton
                } else {
                    null
                },
                onAction = if (syncState.errorRequiresSettings && compatibilityError == null) {
                    { openAppSystemSettings() }
                } else {
                    null
                },
            )
        }

        val normalizedRemoteCode = com.yawave.app.sync.relay.normalizeJoinCode(remoteCodeInput)
        Text(
            text = strings.offlineRoomRemoteCodeSectionTitle,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YaTextField(
                value = remoteCodeInput,
                onValueChange = { raw ->
                    remoteCodeInput = com.yawave.app.sync.relay.formatJoinCode(raw)
                    inputError = null
                    controller.clearError()
                },
                placeholder = strings.offlineRoomRemoteCodePlaceholder,
                leadingIcon = null,
                height = 38.dp,
                inputTransformation = InputTransformation {
                    val original = asCharSequence().toString()
                    val formatted = com.yawave.app.sync.relay.formatJoinCode(original)
                    if (formatted != original) {
                        replace(0, length, formatted)
                    }
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = {
                    if (normalizedRemoteCode.length == 8 && !syncState.isJoiningByCode) {
                        controller.joinByRemoteCode(remoteCodeInput)
                    }
                },
                modifier = Modifier.weight(1f),
            )
            YaPillButton(
                text = if (syncState.isJoiningByCode) {
                    strings.offlineRoomRemoteCodeJoining
                } else {
                    strings.offlineRoomRemoteCodeJoinButton
                },
                primary = true,
                enabled = normalizedRemoteCode.length == 8 && !syncState.isJoiningByCode,
                height = 38.dp,
                onClick = { controller.joinByRemoteCode(remoteCodeInput) },
            )
        }

        YaDivider(color = colors.outlineColorPrimaryDisabled)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Доступные комнаты в сети",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YaPillButton(
                    text = if (syncState.isDiscoveringHosts) "Пауза" else "Сканировать",
                    onClick = {
                        if (syncState.isDiscoveringHosts) {
                            controller.stopNearbyDiscovery()
                        } else {
                            controller.startNearbyDiscovery()
                        }
                    },
                    height = 32.dp,
                )
                YaPillButton(
                    text = "Обновить",
                    onClick = {
                        controller.stopNearbyDiscovery()
                        controller.startNearbyDiscovery()
                    },
                    height = 32.dp,
                )
            }
        }

        if (syncState.nearbyHosts.isEmpty()) {
            Text(
                text = if (syncState.isDiscoveringHosts) {
                    "Идёт поиск комнат в локальной сети…"
                } else {
                    "Доступные комнаты в сети не найдены."
                },
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 13.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                syncState.nearbyHosts.forEach { service ->
                    val serviceKey = "${service.serviceName}|${service.host}|${service.port}"
                    val isSelected = selectedNearbyServiceKey == serviceKey
                    val hasLegacyToken = !service.txtValue("token").isNullOrBlank()
                    val platform = service.txtValue("platform")?.takeIf { it.isNotBlank() }
                    val roomName = service.txtValue("roomId")?.takeIf { it.isNotBlank() } ?: service.serviceName
                    val hostCaps = service.hostCapabilities()
                    val compat = OfflineRoomNegotiator.evaluatePair(OfflineRoomVersion.LOCAL_CAPABILITIES, hostCaps)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.controlsColorSecondaryCardEnabled)
                            .border(
                                1.dp,
                                if (isSelected) {
                                    colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.7f)
                                } else {
                                    colors.outlineColorPrimaryDisabled.copy(alpha = 0.5f)
                                },
                                RoundedCornerShape(12.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = roomName,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append("${service.host}:${service.port}")
                                        if (platform != null) append(" · $platform")
                                    },
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!compat.isCompatible) {
                                    Text(
                                        text = "${strings.offlineRoomCompatibilityIncompatible}: ${formatIncompatibilityMessage(compat, strings)}",
                                        color = colors.messageColorErrorTextEnabled,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    )
                                } else if (compat.isDowngraded && compat.restrictedFeatures.isNotEmpty()) {
                                    Text(
                                        text = strings.offlineRoomCompatibilityLimitedMode,
                                        color = colors.controlsColorPrimaryDefaultEnabled,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    )
                                }
                            }
                            if (isSelected) {
                                YaPillButton(
                                    text = "Отмена",
                                    primary = false,
                                    height = 34.dp,
                                    onClick = {
                                        controller.cancelPendingPinAuth()
                                        selectedNearbyServiceKey = null
                                        nearbyPinInput = ""
                                        controller.clearError()
                                    },
                                )
                            } else {
                                YaPillButton(
                                    text = "Войти",
                                    primary = true,
                                    enabled = compat.isCompatible && !syncState.isVerifyingPin,
                                    height = 34.dp,
                                    onClick = {
                                        if (hasLegacyToken) {
                                            controller.joinNearbyHost(service)
                                        } else {
                                            selectedNearbyServiceKey = serviceKey
                                            nearbyPinInput = ""
                                            inputError = null
                                            controller.clearError()
                                        }
                                    },
                                )
                            }
                        }

                        if (isSelected) {
                            val pinFocusRequester = remember(serviceKey) { FocusRequester() }
                            LaunchedEffect(serviceKey) {
                                runCatching { pinFocusRequester.requestFocus() }
                            }
                            YaDivider(color = colors.outlineColorPrimaryDisabled.copy(alpha = 0.6f))
                            Text(
                                text = "Введите 6-значный пин-код с экрана хоста",
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = 12.sp,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                YaTextField(
                                    value = nearbyPinInput,
                                    onValueChange = { raw ->
                                        nearbyPinInput = SessionTokenValidator.normalizePin(raw)
                                            .take(SessionTokenValidator.DEFAULT_PIN_LENGTH)
                                        inputError = null
                                        controller.clearError()
                                    },
                                    placeholder = "Пин-код (6 цифр)",
                                    leadingIcon = null,
                                    height = 38.dp,
                                    focusRequester = pinFocusRequester,
                                    inputTransformation = InputTransformation {
                                        val original = asCharSequence().toString()
                                        val filtered = SessionTokenValidator.normalizePin(original)
                                            .take(SessionTokenValidator.DEFAULT_PIN_LENGTH)
                                        if (filtered != original) {
                                            replace(0, length, filtered)
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                    onKeyboardAction = {
                                        if (nearbyPinInput.length == SessionTokenValidator.DEFAULT_PIN_LENGTH && !syncState.isVerifyingPin) {
                                            controller.joinNearbyHost(service, pin = nearbyPinInput)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                YaPillButton(
                                    text = if (syncState.isVerifyingPin) "Проверка…" else "Войти",
                                    primary = true,
                                    enabled = nearbyPinInput.length == SessionTokenValidator.DEFAULT_PIN_LENGTH && !syncState.isVerifyingPin,
                                    height = 38.dp,
                                    onClick = {
                                        controller.joinNearbyHost(service, pin = nearbyPinInput)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        YaDivider(color = colors.outlineColorPrimaryDisabled)

        Text(
            text = "По ссылке-приглашению",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YaTextField(
                value = inviteInput,
                onValueChange = {
                    inviteInput = it
                    inputError = null
                },
                placeholder = "yawave-sync://v1?...",
                leadingIcon = YaIconId.Link,
                modifier = Modifier.weight(1f),
            )
            YaPillButton(
                text = "Войти",
                primary = true,
                enabled = inviteInput.isNotBlank(),
                onClick = { controller.joinByInviteUri(inviteInput) },
            )
        }

        YaDivider(color = colors.outlineColorPrimaryDisabled)

        Text(
            text = "Или вручную (IP:порт и токен)",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YaTextField(
                value = endpointInput,
                onValueChange = {
                    endpointInput = it
                    inputError = null
                },
                placeholder = "192.168.1.10:8080",
                leadingIcon = null,
                modifier = Modifier.weight(1f),
            )
            YaTextField(
                value = tokenInput,
                onValueChange = {
                    tokenInput = it
                    inputError = null
                },
                placeholder = "Токен",
                leadingIcon = null,
                modifier = Modifier.weight(0.8f),
            )
        }
        inputError?.let { msg ->
            Text(
                text = msg,
                color = colors.messageColorErrorTextEnabled,
                fontSize = 13.sp,
            )
        }
        YaPillButton(
            text = "Подключиться",
            primary = true,
            enabled = endpointInput.isNotBlank() && tokenInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val parsed = parseHostPort(endpointInput)
                if (parsed == null) {
                    inputError = "Введите адрес в формате IP:порт (например, 192.168.1.10:8080)"
                } else {
                    inputError = null
                    controller.joinByManualEndpoint(parsed.first, parsed.second, tokenInput)
                }
            },
        )
    }
}

@Composable
private fun SyncCardContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YaWaveTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.controlsColorSecondaryCardEnabled)
            .border(1.dp, colors.outlineColorPrimaryDisabled.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun SyncBannerCard(
    text: String,
    accentColor: Color,
    onDismiss: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = text,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                lineHeight = 19.sp,
            )
            if (actionLabel != null && onAction != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(accentColor.copy(alpha = 0.22f))
                        .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(100.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onAction)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = actionLabel,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (onDismiss != null) {
            YaCircleButton(
                icon = YaIconId.CloseSmall,
                onClick = onDismiss,
                size = 28.dp,
                iconSize = 14.dp,
                contentDescription = "Закрыть",
            )
        }
    }
}

@Composable
private fun OfflineRoomDisabledCard(
    hint: String,
    description: String,
    buttonLabel: String,
    onOpenSettings: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    SyncCardContainer {
        Text(
            text = hint,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = description,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        YaPillButton(
            text = buttonLabel,
            icon = YaIconId.Settings,
            primary = true,
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun ManualWifiFallbackCard(
    pending: PendingManualWifiUi,
    onCopyText: (String) -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    var copiedLabel by remember { mutableStateOf<String?>(null) }

    SyncCardContainer {
        Text(
            text = "Подключитесь к Wi-Fi сети хоста",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = when (pending.reason) {
                HotspotFallbackReason.EntitlementUnavailable ->
                    "Автоматическое переключение Wi-Fi недоступно без системного entitlement. Отсканируйте QR-код камерой или введите данные сети вручную."
                HotspotFallbackReason.PlatformUnsupported ->
                    "На этой платформе подключитесь к Wi-Fi точке доступа хоста вручную, затем продолжите вход в комнату."
                HotspotFallbackReason.PermissionOrSystemError ->
                    "Не удалось подключиться к Wi-Fi автоматически. Подключитесь вручную по QR-коду или паролю."
            },
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            QrCodeCanvas(payload = pending.wifiQrPayload, size = 196.dp)
        }

        pending.ssid?.takeIf { it.isNotBlank() }?.let { ssid ->
            CopyableValueRow(
                label = "Сеть (SSID)",
                value = ssid,
                copied = copiedLabel == "ssid",
                onCopy = {
                    onCopyText(ssid)
                    copiedLabel = "ssid"
                },
            )
        }
        pending.passphrase?.takeIf { it.isNotBlank() }?.let { pass ->
            CopyableValueRow(
                label = "Пароль",
                value = pass,
                copied = copiedLabel == "pass",
                onCopy = {
                    onCopyText(pass)
                    copiedLabel = "pass"
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YaPillButton(
                text = "Подключено к Wi-Fi — войти в комнату",
                primary = true,
                onClick = onContinue,
                modifier = Modifier.weight(1f),
            )
            YaPillButton(
                text = "Отмена",
                onClick = onCancel,
            )
        }
    }
}

@Composable
private fun ActiveStatusCard(
    state: SyncRoomUiState,
    hostProximityHint: String? = null,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val compat = state.compatibility
    val restrictedLabels = compat.restrictedFeatures
        .sortedBy { it.ordinal }
        .map { formatFeatureLabel(it, strings) }

    SyncCardContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state.role == SyncRole.HOST) "Вы — Хост комнаты" else "Вы — Гость комнаты",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = phaseLabel(state.phase),
                color = colors.controlsColorPrimaryDefaultEnabled,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        StatusMetricRow("Комната", state.roomId ?: "—")
        StatusMetricRow("Транспорт", transportLabel(state.transportKind, strings))
        StatusMetricRow("Подключено устройств", state.connectedPeers.toString())
        state.hostEndpointLabel?.let { endpoint ->
            val endpointTitle = if (state.transportKind == TransportKind.REMOTE_RELAY_WEBSOCKET) {
                "Сервер"
            } else {
                "Адрес хоста"
            }
            StatusMetricRow(endpointTitle, endpoint)
        }
        state.currentTrackTitle?.let { title ->
            StatusMetricRow("Текущий трек", title)
        }
        state.activeTrackSource?.let { source ->
            StatusMetricRow("Источник трека", trackSourceLabel(source))
        }
        if (compat.isDowngraded && compat.restrictedFeatures.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.offlineRoomCompatibilityLimitedMode,
                    color = colors.controlsColorPrimaryDefaultEnabled,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${strings.offlineRoomRestrictedFeaturesLabel}: ${restrictedLabels.joinToString(", ")}",
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        if (!hostProximityHint.isNullOrBlank()) {
            Text(
                text = hostProximityHint,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
internal fun HostQrInviteCard(
    inviteUri: String,
    wifiQrPayload: String?,
    roomPin: String? = null,
    remoteJoinCode: String? = null,
    onCopyPin: () -> Unit = {},
    onCopyJoinCode: () -> Unit = {},
    onCopyLink: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    var showWifiQr by rememberSaveable(inviteUri, wifiQrPayload) { mutableStateOf(false) }
    var copied by remember(inviteUri) { mutableStateOf(false) }
    var pinCopied by remember(roomPin) { mutableStateOf(false) }
    var codeCopied by remember(remoteJoinCode) { mutableStateOf(false) }
    val activePayload = if (showWifiQr && !wifiQrPayload.isNullOrBlank()) wifiQrPayload else inviteUri

    SyncCardContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Приглашение в комнату",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!wifiQrPayload.isNullOrBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    QrTabChip(
                        label = "Комната",
                        selected = !showWifiQr,
                        onClick = { showWifiQr = false },
                    )
                    QrTabChip(
                        label = "Wi-Fi",
                        selected = showWifiQr,
                        onClick = { showWifiQr = true },
                    )
                }
            }
        }

        if (!remoteJoinCode.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.controlsColorSecondaryCardEnabled)
                    .border(
                        1.dp,
                        colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.55f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = strings.offlineRoomRemoteCodeLabel,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = com.yawave.app.sync.relay.formatJoinCode(remoteJoinCode),
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                    )
                    Text(
                        text = strings.offlineRoomRemoteCodeHint,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                YaPillButton(
                    text = if (codeCopied) "Скопировано" else "Копировать",
                    icon = if (codeCopied) YaIconId.Check else null,
                    height = 34.dp,
                    onClick = {
                        onCopyJoinCode()
                        codeCopied = true
                    },
                )
            }
        }

        if (!roomPin.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.controlsColorSecondaryCardEnabled)
                    .border(
                        1.dp,
                        colors.outlineColorPrimaryDisabled.copy(alpha = 0.6f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Пин-код для входа",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = SessionTokenValidator.formatPinForDisplay(roomPin),
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                    )
                    Text(
                        text = "Для подключения из списка доступных комнат",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                }
                YaPillButton(
                    text = if (pinCopied) "Скопировано" else "Копировать",
                    icon = if (pinCopied) YaIconId.Check else null,
                    height = 34.dp,
                    onClick = {
                        onCopyPin()
                        pinCopied = true
                    },
                )
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            QrCodeCanvas(payload = activePayload, size = 204.dp)
        }

        Text(
            text = inviteUri,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        YaPillButton(
            text = if (copied) "Ссылка скопирована" else "Копировать ссылку",
            icon = if (copied) YaIconId.Check else YaIconId.Link,
            onClick = {
                onCopyLink()
                copied = true
            },
        )
    }
}

@Composable
private fun TelemetryCalibrationCard(
    state: SyncRoomUiState,
    onBluetoothOffsetChange: (Long) -> Unit,
    showBluetoothOffsetSlider: Boolean = true,
) {
    val colors = YaWaveTheme.colors
    SyncCardContainer {
        Text(
            text = "Телеметрия и калибровка",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TelemetryTile(
                label = "RTT",
                value = "${state.rttMs} мс",
                modifier = Modifier.weight(1f),
            )
            TelemetryTile(
                label = "Джиттер",
                value = "±${state.clockJitterMs} мс",
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TelemetryTile(
                label = "Дрейф",
                value = "${state.driftMs} мс",
                modifier = Modifier.weight(1f),
            )
            TelemetryTile(
                label = "Скорость",
                value = formatRate(state.playbackRate),
                modifier = Modifier.weight(1f),
            )
        }

        state.trackTransferProgress?.let { progress ->
            val pct = (progress.coerceIn(0f, 1f) * 100f).roundToInt()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Передача трека с хоста",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "$pct%",
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = colors.controlsColorPrimaryDefaultEnabled,
                    trackColor = colors.sliderColorPrimaryProgress,
                )
            }
        }

        if (showBluetoothOffsetSlider) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Смещение Bluetooth: ${state.bluetoothLatencyOffsetMs} мс",
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (state.bluetoothLatencyOffsetMs != 0L) {
                        Text(
                            text = "Сброс",
                            color = colors.controlsColorPrimaryDefaultEnabled,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onBluetoothOffsetChange(0L) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                val bluetoothOffsetValue = state.bluetoothLatencyOffsetMs.toFloat().coerceIn(-300f, 300f)
                val bluetoothOffsetSliderState = rememberSliderState(
                    value = bluetoothOffsetValue,
                    trackRange = -300f..300f,
                )
                bluetoothOffsetSliderState.value = bluetoothOffsetValue
                Slider(
                    state = bluetoothOffsetSliderState,
                    onValueChange = { onBluetoothOffsetChange(it.roundToLong()) },
                    colors = SliderDefaults.colors(
                        thumbColor = colors.controlsColorPrimaryDefaultEnabled,
                        activeTrackColor = colors.controlsColorPrimaryDefaultEnabled,
                        inactiveTrackColor = colors.sliderColorPrimaryProgress,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "-300 мс",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = "0 мс",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = "+300 мс",
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun QrCodeCanvas(
    payload: String,
    size: Dp,
) {
    val matrix = remember(payload) {
        runCatching { QrCodeEncoder.encode(payload) }.getOrNull()
    }
    if (matrix == null) {
        val colors = YaWaveTheme.colors
        Text(
            text = "QR-код слишком длинный для отображения (${payload.length} симв.)",
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 13.sp,
        )
        return
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val count = matrix.size
            val cellSize = this.size.width / count.toFloat()
            for (y in 0 until count) {
                for (x in 0 until count) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(x * cellSize, y * cellSize),
                            size = Size(cellSize + 0.5f, cellSize + 0.5f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QrTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val bg = if (selected) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorSecondaryDefaultEnabled
    val fg = if (selected) colors.controlsColorPrimaryOnDefaultEnabled else colors.controlsColorSecondaryOnDefaultEnabled
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CopyableValueRow(
    label: String,
    value: String,
    copied: Boolean,
    onCopy: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
            )
            Text(
                text = value,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        YaPillButton(
            text = if (copied) "Скопировано" else "Копировать",
            icon = if (copied) YaIconId.Check else null,
            height = 34.dp,
            onClick = onCopy,
        )
    }
}

@Composable
private fun StatusMetricRow(
    label: String,
    value: String,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 14.sp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 12.sp,
        )
        Text(
            text = value,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun phaseLabel(phase: SyncSessionPhase): String = when (phase) {
    SyncSessionPhase.IDLE -> "Ожидание"
    SyncSessionPhase.CONNECTING -> "Подключение"
    SyncSessionPhase.SYNCING_CLOCK -> "Синхронизация часов"
    SyncSessionPhase.LOADING_TRACK -> "Загрузка трека"
    SyncSessionPhase.READY -> "Готово"
    SyncSessionPhase.PLAYING -> "Воспроизведение"
    SyncSessionPhase.PAUSED -> "Пауза"
    SyncSessionPhase.ENDED -> "Завершено"
    SyncSessionPhase.ERROR -> "Ошибка"
}

private fun transportLabel(kind: TransportKind?, strings: AppStrings): String = when (kind) {
    TransportKind.LOCAL_WIFI_WEBSOCKET -> "Локальный Wi-Fi / LAN"
    TransportKind.LOCAL_BLE -> "Bluetooth LE"
    TransportKind.REMOTE_RELAY_WEBSOCKET -> strings.offlineRoomTransportRemote
    null -> "—"
}

private fun trackSourceLabel(source: TrackReadySource): String = when (source) {
    TrackReadySource.ONLINE_STREAM -> "Онлайн-поток"
    TrackReadySource.LOCAL_CACHE -> "Локальный кэш"
    TrackReadySource.DOWNLOADED_FROM_HOST -> "Скачано с хоста"
}

private fun formatRate(rate: Float): String {
    val hundredths = (rate * 100f).roundToInt()
    val whole = hundredths / 100
    val frac = kotlin.math.abs(hundredths % 100)
    val fracStr = if (frac < 10) "0$frac" else frac.toString()
    return "$whole.$fracStr×"
}

internal fun formatFeatureLabel(
    feature: OfflineRoomFeature,
    strings: AppStrings,
): String = when (feature) {
    OfflineRoomFeature.CORE_PLAYBACK -> strings.offlineRoomFeatureCorePlayback
    OfflineRoomFeature.QUEUE_SYNC -> strings.offlineRoomFeatureQueueSync
    OfflineRoomFeature.SCHEDULED_TRANSITIONS -> strings.offlineRoomFeatureTransitions
    OfflineRoomFeature.GUEST_ACTIONS -> strings.offlineRoomFeatureGuestActions
    OfflineRoomFeature.ONLINE_STREAM_SYNC -> strings.offlineRoomFeatureOnlineSync
    OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC -> strings.offlineRoomFeatureDjSync
}

internal fun formatIncompatibilityMessage(
    compat: RoomNegotiatedCompatibility,
    strings: AppStrings,
): String = when (compat.incompatibilityReason) {
    RoomIncompatibilityReason.LOCAL_TOO_OLD -> strings.offlineRoomIncompatibleLocalTooOld
    RoomIncompatibilityReason.REMOTE_TOO_OLD -> strings.offlineRoomIncompatibleRemoteTooOld
    RoomIncompatibilityReason.MISSING_CORE_FEATURE -> strings.offlineRoomIncompatibleMissingCore
    null -> strings.offlineRoomCompatibilityIncompatible
}

private fun parseHostPort(raw: String): Pair<String, Int>? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val colonIdx = trimmed.lastIndexOf(':')
    if (colonIdx <= 0 || colonIdx == trimmed.lastIndex) return null
    val hostPart = trimmed.substring(0, colonIdx).trim().removePrefix("[").removeSuffix("]")
    val portPart = trimmed.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
    if (hostPart.isBlank() || portPart !in 1..65535) return null
    return hostPart to portPart
}
