package com.yawave.app.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yawave.app.auth.currentEpochMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.ynison.YnisonDeviceType
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.SettingsSliderTrack
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSwitch
import com.yawave.app.ui.components.YnisonIcons
import kotlin.math.abs
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncDeviceUi
import com.yawave.app.ui.state.CloudSyncMode
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveColors
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt

internal fun cloudSyncStatusLabel(
    state: CloudSyncConnectionState,
    strings: AppStrings,
): String = when (state) {
    CloudSyncConnectionState.Connected -> strings.ynisonStatusConnected
    CloudSyncConnectionState.Connecting -> strings.ynisonStatusConnecting
    CloudSyncConnectionState.Reconnecting -> strings.ynisonStatusReconnecting
    CloudSyncConnectionState.Disconnected -> strings.ynisonStatusDisconnected
    CloudSyncConnectionState.Displaced -> strings.ynisonStatusDisplaced
    CloudSyncConnectionState.ProtocolV1Incompatible -> strings.ynisonStatusV1Incompatible
    CloudSyncConnectionState.PausedByProtection -> strings.ynisonStatusPausedByProtection
    CloudSyncConnectionState.Unauthorized -> strings.ynisonStatusUnauthorized
}

internal fun cloudSyncStatusDotColor(
    state: CloudSyncConnectionState,
    colors: YaWaveColors,
): Color = when (state) {
    CloudSyncConnectionState.Connected -> colors.messageColorSuccessfulTextEnabled
    CloudSyncConnectionState.Connecting,
    CloudSyncConnectionState.Reconnecting,
    CloudSyncConnectionState.PausedByProtection,
    CloudSyncConnectionState.ProtocolV1Incompatible,
    -> colors.controlsColorPrimaryDefaultEnabled
    CloudSyncConnectionState.Displaced,
    CloudSyncConnectionState.Unauthorized,
    -> colors.messageColorErrorTextEnabled
    CloudSyncConnectionState.Disconnected -> colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.5f)
}

@Composable
fun YnisonDevicesContent(
    cloudSync: CloudSyncUiState,
    onTakeOverHere: () -> Unit,
    onTransferTo: (String) -> Unit,
    onDeviceVolumeChange: (String, Float) -> Unit,
    onTogglePrivateGroup: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val statusColor = cloudSyncStatusDotColor(cloudSync.connectionState, colors)
    val statusText = cloudSyncStatusLabel(cloudSync.connectionState, colors.let { strings })
    val activeDevice = cloudSync.activeDevice
    val selfDevice = remember(cloudSync.devices, cloudSync.myDeviceId, cloudSync.myDeviceTitle, activeDevice) {
        cloudSync.devices.firstOrNull { it.isSelf }
            ?: CloudSyncDeviceUi(
                id = cloudSync.myDeviceId,
                title = cloudSync.myDeviceTitle.ifBlank { strings.ynisonThisDevice },
                type = YnisonDeviceType.WEB_DESKTOP,
                appName = "YaWave",
                isActive = activeDevice == null || activeDevice.isSelf,
                isSelf = true,
                isOffline = false,
                volume = 1f,
                canBePlayer = true,
                canBeVolumeControlled = true,
            )
    }
    val otherDevices = remember(cloudSync.devices) {
        cloudSync.devices.filter { !it.isSelf && it.canBePlayer && !it.isOffline }
    }

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val topBlurFadePx = with(density) { 24.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactor by remember(scrollState, topBlurFadePx) {
        derivedStateOf { (scrollState.value / topBlurFadePx).coerceIn(0f, 1f) }
    }
    val canScrollForward by remember(scrollState) {
        derivedStateOf { scrollState.canScrollForward }
    }
    val bottomBlurFactor by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "ynisonDevicesBottomBlurFactor",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .progressiveEdgeBlur(
                topHeight = 24.dp,
                bottomHeight = 24.dp,
                topMaxRadius = 16.dp * topBlurFactor,
                bottomMaxRadius = 16.dp * bottomBlurFactor,
                enabled = !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
            )
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header: title + status dot/label
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = strings.ynisonDevicesTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Text(
                    text = statusText,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Non-fatal warning / action cards
        if (!cloudSync.enabled) {
            YnisonNoticeCard(
                message = strings.ynisonDisabledNotice,
                accentColor = colors.controlsColorPrimaryTextEnabled,
                actionLabel = strings.cloudSyncOpenSettings,
                onAction = onOpenSettings,
            )
        } else {
            if (cloudSync.v1IncompatibleActiveDevice ||
                cloudSync.connectionState == CloudSyncConnectionState.ProtocolV1Incompatible
            ) {
                YnisonNoticeCard(
                    message = strings.ynisonV1IncompatibleNotice,
                    accentColor = colors.controlsColorPrimaryDefaultEnabled,
                    actionLabel = strings.ynisonTransferPlaybackHere,
                    onAction = onTakeOverHere,
                )
            }
            when (cloudSync.connectionState) {
                CloudSyncConnectionState.Displaced -> {
                    YnisonNoticeCard(
                        message = strings.ynisonDisplacedNotice,
                        accentColor = Color(0xFFFF453A),
                        actionLabel = strings.ynisonReconnect,
                        onAction = onReconnect,
                    )
                }
                CloudSyncConnectionState.PausedByProtection -> {
                    YnisonNoticeCard(
                        message = strings.ynisonPausedByProtectionNotice,
                        accentColor = colors.controlsColorPrimaryDefaultEnabled,
                        actionLabel = strings.ynisonReconnect,
                        onAction = onReconnect,
                    )
                }
                CloudSyncConnectionState.Unauthorized -> {
                    YnisonNoticeCard(
                        message = strings.ynisonUnauthorizedNotice,
                        accentColor = Color(0xFFFF453A),
                        actionLabel = null,
                        onAction = {},
                    )
                }
                else -> Unit
            }
        }

        // This device row
        val selfIsActive = selfDevice.isActive && !cloudSync.isRemoteControlling
        YnisonDeviceRow(
            icon = YnisonIcons.iconForDeviceType(selfDevice.type),
            title = selfDevice.title.ifBlank { strings.ynisonThisDevice },
            subtitle = if (selfIsActive) strings.ynisonThisDevice else strings.ynisonTransferPlaybackHere,
            isActive = selfIsActive,
            enabled = cloudSync.enabled,
            onClick = {
                if (!selfIsActive) onTakeOverHere()
            },
        )

        // Active remote device volume slider
        if (cloudSync.isRemoteControlling && activeDevice != null && activeDevice.canBeVolumeControlled) {
            RemoteDeviceVolumeSlider(
                deviceId = activeDevice.id,
                volume = activeDevice.volume,
                onVolumeChange = { vol -> onDeviceVolumeChange(activeDevice.id, vol) },
            )
        }

        // Simultaneous multi-device playback toggle
        if (cloudSync.enabled && cloudSync.mode == CloudSyncMode.Standard) {
            if (cloudSync.isRemoteControlling) {
                SimultaneousPlaybackToggleRow(
                    title = strings.ynisonSimultaneousTitle,
                    description = strings.ynisonSimultaneousDesc,
                    checked = cloudSync.simultaneousPlaybackEnabled,
                    onCheckedChange = onToggleSimultaneousPlayback,
                )
            } else if (selfIsActive && otherDevices.isNotEmpty()) {
                SimultaneousPlaybackToggleRow(
                    title = strings.ynisonSimultaneousKeepOnTransferTitle,
                    description = strings.ynisonSimultaneousKeepOnTransferDesc,
                    checked = cloudSync.simultaneousPlaybackEnabled,
                    onCheckedChange = onToggleSimultaneousPlayback,
                )
            }
        }

        // Other online playable devices
        Text(
            text = strings.ynisonOtherDevices,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )

        if (cloudSync.mode == CloudSyncMode.PrivateGroup) {
            Text(
                text = strings.ynisonPrivateGroupHint,
                color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.78f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        } else if (otherDevices.isEmpty()) {
            Text(
                text = strings.ynisonNoOtherDevices,
                color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.78f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                otherDevices.forEach { dev ->
                    YnisonDeviceRow(
                        icon = YnisonIcons.iconForDeviceType(dev.type),
                        title = dev.title,
                        subtitle = dev.appName.takeIf { it.isNotBlank() && it != dev.title },
                        isActive = dev.isActive,
                        enabled = cloudSync.enabled,
                        onClick = {
                            if (!dev.isActive) onTransferTo(dev.id)
                        },
                    )
                }
            }
        }

        HorizontalDivider(color = colors.outlineColorPrimaryDisabled)

        // Footer: Private Group compact switch + Open Sync Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                YaSwitch(
                    checked = cloudSync.mode == CloudSyncMode.PrivateGroup,
                    onCheckedChange = onTogglePrivateGroup,
                    enabled = cloudSync.enabled,
                )
                Text(
                    text = strings.cloudSyncPrivateGroupTitle,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = strings.cloudSyncOpenSettings,
                color = colors.controlsColorPrimaryDefaultEnabled,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun YnisonDeviceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val bgColor = when {
        isActive -> colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.16f)
        hovered && enabled -> colors.controlsColorSecondaryDefaultHovered
        else -> colors.controlsColorSecondaryDefaultEnabled.copy(alpha = 0.55f)
    }
    val borderColor = if (isActive) {
        colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.5f)
    } else {
        Color.Transparent
    }
    val iconTint = if (isActive) {
        colors.controlsColorPrimaryDefaultEnabled
    } else {
        colors.controlsColorPrimaryTextEnabledVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .hoverable(interaction)
            .then(if (enabled && !isActive) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = if (isActive) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isActive) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled),
            )
        }
    }
}

@Composable
private fun YnisonNoticeCard(
    message: String,
    accentColor: Color,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accentColor.copy(alpha = 0.12f), shape)
            .border(1.dp, accentColor.copy(alpha = 0.35f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (!actionLabel.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = actionLabel,
                    color = colors.controlsColorPrimaryOnDefaultEnabled,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private const val REMOTE_VOLUME_DRAG_THROTTLE_MS = 75L
private const val REMOTE_VOLUME_PENDING_HOLD_MS = 1_800L

@Composable
private fun SimultaneousPlaybackToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val accent = colors.controlsColorPrimaryDefaultEnabled
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (checked) accent.copy(alpha = 0.14f)
                else colors.controlsColorSecondaryDefaultEnabled.copy(alpha = 0.5f),
            )
            .border(
                width = 1.dp,
                color = if (checked) accent.copy(alpha = 0.42f) else Color.Transparent,
                shape = shape,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = description,
                color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.8f),
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        YaSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun RemoteDeviceVolumeSlider(
    deviceId: String,
    volume: Float,
    onVolumeChange: (Float) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    var isDragging by remember(deviceId) { mutableStateOf(false) }
    var localVolume by remember(deviceId) { mutableFloatStateOf(volume.coerceIn(0f, 1f)) }
    var lastSentAtMs by remember(deviceId) { mutableLongStateOf(0L) }
    var pendingTargetVolume by remember(deviceId) { mutableStateOf<Float?>(null) }
    var pendingUntilMs by remember(deviceId) { mutableLongStateOf(0L) }

    LaunchedEffect(volume, isDragging, pendingTargetVolume, pendingUntilMs) {
        if (isDragging) return@LaunchedEffect
        val incoming = volume.coerceIn(0f, 1f)
        val pending = pendingTargetVolume
        val now = currentEpochMillis()
        if (pending != null && now < pendingUntilMs) {
            if (abs(incoming - pending) <= 0.025f) {
                pendingTargetVolume = null
                pendingUntilMs = 0L
                localVolume = incoming
            }
            return@LaunchedEffect
        }
        pendingTargetVolume = null
        localVolume = incoming
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.controlsColorSecondaryDefaultEnabled.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = strings.ynisonRemoteVolume,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YaIcon(
                icon = if (localVolume <= 0.001f) YaIconId.VolumeOff else YaIconId.Volume,
                size = 16.dp,
                tint = colors.controlsColorPrimaryTextEnabledVariant,
            )
            SettingsSliderTrack(
                fraction = localVolume,
                onFractionChange = { next ->
                    val clamped = next.coerceIn(0f, 1f)
                    localVolume = clamped
                    pendingTargetVolume = clamped
                    val now = currentEpochMillis()
                    pendingUntilMs = now + REMOTE_VOLUME_PENDING_HOLD_MS
                    if (now - lastSentAtMs >= REMOTE_VOLUME_DRAG_THROTTLE_MS) {
                        lastSentAtMs = now
                        onVolumeChange(clamped)
                    }
                },
                pointerInputKey = deviceId,
                onDragStart = {
                    isDragging = true
                },
                onChangeFinished = { finalFraction ->
                    val clamped = finalFraction.coerceIn(0f, 1f)
                    isDragging = false
                    localVolume = clamped
                    pendingTargetVolume = clamped
                    val now = currentEpochMillis()
                    lastSentAtMs = now
                    pendingUntilMs = now + REMOTE_VOLUME_PENDING_HOLD_MS
                    onVolumeChange(clamped)
                },
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(localVolume * 100f).roundToInt()}%",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(34.dp),
            )
        }
    }
}

@Composable
fun YnisonDevicesPopup(
    expanded: Boolean,
    cloudSync: CloudSyncUiState,
    onDismissRequest: () -> Unit,
    onTakeOverHere: () -> Unit,
    onTransferTo: (String) -> Unit,
    onDeviceVolumeChange: (String, Float) -> Unit,
    onTogglePrivateGroup: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    preferAbove: Boolean = true,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(16.dp)
    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        preferAbove = preferAbove,
        horizontalAlignment = Alignment.End,
        gap = 8.dp,
        focusable = true,
    ) {
        Box(
            modifier = Modifier
                .width(336.dp)
                .heightIn(max = 460.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.45f),
                    spotColor = Color.Black.copy(alpha = 0.55f),
                )
                .clip(shape)
                .background(colors.backgroundColorPrimaryEnabledPopover, shape)
                .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                .padding(16.dp),
        ) {
            YnisonDevicesContent(
                cloudSync = cloudSync,
                onTakeOverHere = {
                    onTakeOverHere()
                    onDismissRequest()
                },
                onTransferTo = { id ->
                    onTransferTo(id)
                    onDismissRequest()
                },
                onDeviceVolumeChange = onDeviceVolumeChange,
                onTogglePrivateGroup = onTogglePrivateGroup,
                onReconnect = onReconnect,
                onOpenSettings = {
                    onDismissRequest()
                    onOpenSettings()
                },
                onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YnisonDevicesBottomSheet(
    cloudSync: CloudSyncUiState,
    onDismissRequest: () -> Unit,
    onTakeOverHere: () -> Unit,
    onTransferTo: (String) -> Unit,
    onDeviceVolumeChange: (String, Float) -> Unit,
    onTogglePrivateGroup: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
) {
    val colors = YaWaveTheme.colors
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.backgroundColorPrimaryEnabledPopover,
        contentColor = colors.controlsColorPrimaryTextEnabledVariant,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(colors.outlineColorPrimaryDisabled.copy(alpha = 0.6f)),
            )
        },
    ) {
        YnisonDevicesContent(
            cloudSync = cloudSync,
            onTakeOverHere = {
                onTakeOverHere()
                onDismissRequest()
            },
            onTransferTo = { id ->
                onTransferTo(id)
                onDismissRequest()
            },
            onDeviceVolumeChange = onDeviceVolumeChange,
            onTogglePrivateGroup = onTogglePrivateGroup,
            onReconnect = onReconnect,
            onOpenSettings = {
                onDismissRequest()
                onOpenSettings()
            },
            onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}

@Composable
fun RemoteDeviceBannerStrip(
    activeDevice: CloudSyncDeviceUi,
    onOpenDevices: () -> Unit,
    onSwitchHere: () -> Unit,
    simultaneousPlaybackEnabled: Boolean = false,
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val accent = colors.controlsColorPrimaryDefaultEnabled
    val shape = RoundedCornerShape(12.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.16f), shape)
            .border(1.dp, accent.copy(alpha = 0.42f), shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onOpenDevices)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = YnisonIcons.iconForDeviceType(activeDevice.type),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = strings.ynisonPlayingOnDevice(activeDevice.title),
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(
                    if (simultaneousPlaybackEnabled) accent.copy(alpha = 0.28f)
                    else colors.controlsColorSecondaryDefaultEnabled,
                )
                .border(
                    width = 1.dp,
                    color = if (simultaneousPlaybackEnabled) accent else colors.outlineColorPrimaryDisabled,
                    shape = RoundedCornerShape(999.dp),
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { onToggleSimultaneousPlayback(!simultaneousPlaybackEnabled) }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = strings.ynisonSimultaneousBadge,
                color = if (simultaneousPlaybackEnabled) accent else colors.controlsColorPrimaryTextEnabled,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(accent)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onSwitchHere)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = strings.ynisonSwitchHere,
                color = colors.controlsColorPrimaryOnDefaultEnabled,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
