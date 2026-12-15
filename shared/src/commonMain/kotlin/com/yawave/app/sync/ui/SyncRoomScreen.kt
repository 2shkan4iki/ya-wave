package com.yawave.app.sync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.Fmt
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.discovery.QrCodeEncoder
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.transport.TransportKind
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
fun SyncRoomScreen(
    store: AppStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = store.syncRoomController
    val syncState by controller.state.collectAsState()
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current
    val topOverlay = if (isMobile) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (isMobile) LocalMobileBottomOverlayPadding.current else 0.dp
    val clipboard = LocalClipboardManager.current

    if (isMobile) {
        RegisterMobileTopBar(
            enabled = true,
            title = "Офлайн-комната",
        )
    }

    LaunchedEffect(syncState.isActive) {
        if (!syncState.isActive) {
            controller.startNearbyDiscovery()
        } else {
            controller.stopNearbyDiscovery()
        }
    }

    DisposableEffect(controller) {
        onDispose {
            controller.stopNearbyDiscovery()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledContent)
            .verticalScroll(rememberScrollState())
            .padding(
                start = if (isMobile) 16.dp else 24.dp,
                end = if (isMobile) 16.dp else 24.dp,
                top = if (isMobile) topOverlay + 12.dp else 24.dp,
                bottom = if (isMobile) bottomOverlay + 32.dp else 32.dp,
            ),
    ) {
        if (!isMobile) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                YaCircleButton(
                    icon = YaIconId.ArrowLeftSmall,
                    onClick = onBack,
                    size = 34.dp,
                    iconSize = 16.dp,
                    contentDescription = "Назад",
                )
                Text(
                    text = "Офлайн-комната",
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeHeadlineL,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(24.dp))
        }

        Column(
            modifier = Modifier
                .then(if (isMobile) Modifier else Modifier.widthIn(max = 680.dp))
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            syncState.errorMessage?.let { error ->
                SyncBannerCard(
                    text = error,
                    accentColor = colors.messageColorErrorTextEnabled,
                    onDismiss = controller::clearError,
                )
            }

            syncState.statusMessage?.let { status ->
                SyncBannerCard(
                    text = status,
                    accentColor = colors.controlsColorPrimaryDefaultEnabled,
                )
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
                    ActiveStatusCard(state = syncState)

                    if (syncState.currentTrack != null) {
                        NowPlayingSyncCard(state = syncState)
                    }

                    if (syncState.upcomingTracks.isNotEmpty()) {
                        UpcomingQueueCard(tracks = syncState.upcomingTracks)
                    }

                    if (syncState.role == SyncRole.HOST && syncState.inviteUri != null) {
                        HostQrInviteCard(
                            inviteUri = syncState.inviteUri!!,
                            wifiQrPayload = syncState.wifiQrPayload,
                            onCopyLink = { clipboard.setText(AnnotatedString(syncState.inviteUri!!)) },
                        )
                    }

                    TelemetryCalibrationCard(
                        state = syncState,
                        onBluetoothOffsetChange = controller::setBluetoothLatencyOffsetMs,
                    )

                    YaPillButton(
                        text = "Выйти из комнаты",
                        icon = YaIconId.CloseSmall,
                        onClick = controller::leaveRoom,
                        height = 44.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                else -> {
                    IdleHostCard(
                        canStartHotspot = syncState.canStartHotspot,
                        canUseBle = syncState.canUseBle,
                        onStartLan = {
                            controller.startHostRoom(preferBleOnly = false, preferHotspot = false)
                        },
                        onStartHotspot = {
                            controller.startHostRoom(preferBleOnly = false, preferHotspot = true)
                        },
                        onStartBle = {
                            controller.startHostRoom(preferBleOnly = true, preferHotspot = false)
                        },
                    )

                    IdleGuestCard(
                        nearbyHosts = syncState.nearbyHosts,
                        isDiscovering = syncState.isDiscoveringHosts,
                        onToggleDiscovery = {
                            if (syncState.isDiscoveringHosts) {
                                controller.stopNearbyDiscovery()
                            } else {
                                controller.startNearbyDiscovery()
                            }
                        },
                        onRefreshDiscovery = {
                            controller.stopNearbyDiscovery()
                            controller.startNearbyDiscovery()
                        },
                        onJoinNearby = controller::joinNearbyHost,
                        onJoinInviteUri = controller::joinByInviteUri,
                        onJoinManualEndpoint = controller::joinByManualEndpoint,
                    )
                }
            }
        }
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
        Text(
            text = text,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            modifier = Modifier.weight(1f),
        )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdleHostCard(
    canStartHotspot: Boolean,
    canUseBle: Boolean,
    onStartLan: () -> Unit,
    onStartHotspot: () -> Unit,
    onStartBle: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    SyncCardContainer {
        Text(
            text = "Создать комнату (Хост)",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Делитесь скачанными треками с устройствами рядом с миллисекундной синхронизацией.",
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YaPillButton(
                text = "Локальный Wi-Fi / LAN",
                icon = YaIconId.Vibe,
                primary = true,
                onClick = onStartLan,
            )
            if (canStartHotspot) {
                YaPillButton(
                    text = "Точка доступа (Hotspot)",
                    icon = YaIconId.Users,
                    onClick = onStartHotspot,
                )
            }
            if (canUseBle) {
                YaPillButton(
                    text = "Только BLE",
                    onClick = onStartBle,
                )
            }
        }
    }
}

@Composable
private fun IdleGuestCard(
    nearbyHosts: List<MdnsServiceInfo>,
    isDiscovering: Boolean,
    onToggleDiscovery: () -> Unit,
    onRefreshDiscovery: () -> Unit,
    onJoinNearby: (MdnsServiceInfo) -> Unit,
    onJoinInviteUri: (String) -> Unit,
    onJoinManualEndpoint: (hostIp: String, port: Int, token: String) -> Unit,
) {
    val colors = YaWaveTheme.colors
    var inviteInput by rememberSaveable { mutableStateOf("") }
    var endpointInput by rememberSaveable { mutableStateOf("") }
    var tokenInput by rememberSaveable { mutableStateOf("") }
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }

    SyncCardContainer {
        Text(
            text = "Подключиться (Гость)",
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Устройства рядом (mDNS / Bonjour)",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YaPillButton(
                    text = if (isDiscovering) "Пауза" else "Сканировать",
                    onClick = onToggleDiscovery,
                    height = 34.dp,
                )
                YaPillButton(
                    text = "Обновить",
                    onClick = onRefreshDiscovery,
                    height = 34.dp,
                )
            }
        }

        if (nearbyHosts.isEmpty()) {
            Text(
                text = if (isDiscovering) {
                    "Идёт поиск хостов в локальной сети…"
                } else {
                    "Устройства рядом не найдены."
                },
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 13.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                nearbyHosts.forEach { service ->
                    val platform = service.txtRecords["platform"]?.takeIf { it.isNotBlank() }
                    val roomName = service.txtRecords["roomId"]?.takeIf { it.isNotBlank() } ?: service.serviceName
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
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        YaPillButton(
                            text = "Войти",
                            primary = true,
                            height = 34.dp,
                            onClick = { onJoinNearby(service) },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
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
                onClick = { onJoinInviteUri(inviteInput) },
            )
        }

        Spacer(Modifier.height(4.dp))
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
            primary = false,
            enabled = endpointInput.isNotBlank() && tokenInput.isNotBlank(),
            onClick = {
                val parsed = parseHostPort(endpointInput)
                if (parsed == null) {
                    inputError = "Введите адрес в формате IP:порт (например, 192.168.1.10:8080)"
                } else {
                    inputError = null
                    onJoinManualEndpoint(parsed.first, parsed.second, tokenInput)
                }
            },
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
private fun ActiveStatusCard(state: SyncRoomUiState) {
    val colors = YaWaveTheme.colors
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
        StatusMetricRow("Транспорт", transportLabel(state.transportKind))
        StatusMetricRow("Подключено устройств", state.connectedPeers.toString())
        state.hostEndpointLabel?.let { endpoint ->
            StatusMetricRow("Адрес хоста", endpoint)
        }
        state.currentTrackTitle?.let { title ->
            StatusMetricRow("Текущий трек", title)
        }
    }
}

@Composable
private fun NowPlayingSyncCard(state: SyncRoomUiState) {
    val track = state.currentTrack ?: return
    val colors = YaWaveTheme.colors
    val durationMs = state.playbackDurationMs.takeIf { it > 0L } ?: track.durationMs.coerceAtLeast(0L)
    val positionMs = if (durationMs > 0L) {
        state.playbackPositionMs.coerceIn(0L, durationMs)
    } else {
        state.playbackPositionMs.coerceAtLeast(0L)
    }
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    SyncCardContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Сейчас играет",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            TransitionModeChip(
                mode = state.transitionMode,
                crossfadeDurationMs = state.crossfadeDurationMs,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverImage(
                url = track.coverUrlOrLocalPath,
                size = 64.dp,
                cornerRadius = 12.dp,
                contentDescription = track.title,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = track.title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (track.artists.isNotBlank()) {
                    Text(
                        text = track.artists,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = colors.controlsColorPrimaryDefaultEnabled,
                trackColor = colors.sliderColorPrimaryProgress,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = Fmt.mmSs(positionMs),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                )
                Text(
                    text = Fmt.mmSs(durationMs),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun TransitionModeChip(
    mode: SyncTransitionMode,
    crossfadeDurationMs: Long,
) {
    val colors = YaWaveTheme.colors
    val label = when (mode) {
        SyncTransitionMode.DJ_MIX -> "DJ Mix"
        SyncTransitionMode.CROSSFADE -> {
            val secs = (crossfadeDurationMs / 1000L).coerceAtLeast(1L)
            "Crossfade ${secs}s"
        }
        SyncTransitionMode.NONE -> "Без перехода"
    }
    val bg = if (mode == SyncTransitionMode.NONE) {
        colors.controlsColorSecondaryDefaultEnabled
    } else {
        colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.16f)
    }
    val fg = if (mode == SyncTransitionMode.NONE) {
        colors.controlsColorPrimaryTextEnabled
    } else {
        colors.controlsColorPrimaryDefaultEnabled
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun UpcomingQueueCard(tracks: List<SyncTrackMetadata>) {
    val colors = YaWaveTheme.colors
    SyncCardContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Далее в очереди",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = tracks.size.toString(),
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tracks.forEach { track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.65f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CoverImage(
                        url = track.coverUrlOrLocalPath,
                        size = 40.dp,
                        cornerRadius = 8.dp,
                        contentDescription = track.title,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (track.artists.isNotBlank()) {
                            Text(
                                text = track.artists,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = Fmt.mmSs(track.durationMs.coerceAtLeast(0L)),
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun HostQrInviteCard(
    inviteUri: String,
    wifiQrPayload: String?,
    onCopyLink: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    var showWifiQr by rememberSaveable(inviteUri, wifiQrPayload) { mutableStateOf(false) }
    var copied by remember(inviteUri) { mutableStateOf(false) }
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
                label = "Сдвиг часов",
                value = "${state.clockOffsetMs} мс",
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
            Slider(
                value = state.bluetoothLatencyOffsetMs.toFloat().coerceIn(-300f, 300f),
                onValueChange = { onBluetoothOffsetChange(it.roundToLong()) },
                valueRange = -300f..300f,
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

private fun transportLabel(kind: TransportKind?): String = when (kind) {
    TransportKind.LOCAL_WIFI_WEBSOCKET -> "Локальный Wi-Fi / LAN"
    TransportKind.LOCAL_BLE -> "Bluetooth LE"
    TransportKind.CLOUD_WEBSOCKET -> "Облако"
    null -> "—"
}

private fun formatRate(rate: Float): String {
    val hundredths = (rate * 100f).roundToInt()
    val whole = hundredths / 100
    val frac = kotlin.math.abs(hundredths % 100)
    val fracStr = if (frac < 10) "0$frac" else frac.toString()
    return "$whole.$fracStr×"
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
