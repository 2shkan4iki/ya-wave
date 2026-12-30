package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import com.yawave.app.ui.components.SettingsSliderTrack
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.AppBuildInfo
import com.yawave.app.Platform
import com.yawave.app.PlatformAppIcon
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.getPlatform
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.network.model.RgbColor
import com.yawave.app.offline.OFFLINE_RESERVE_UNLIMITED
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.sync.ui.SyncRoomControlsContent
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.BeatAuraCanvas
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSwitch
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.LocalSplashVisible
import com.yawave.app.ui.shell.cloudSyncStatusDotColor
import com.yawave.app.ui.shell.cloudSyncStatusLabel
import com.yawave.app.ui.shell.rememberRestorableScrollState
import com.yawave.app.ui.shell.v2.FullscreenV2StageStyle
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStorageBreakdown
import com.yawave.app.ui.state.AppStorageCategory
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncMode
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.notifications.NOTIFICATION_CHECK_INTERVAL_OPTIONS
import com.yawave.app.notifications.NotificationPermissionState
import com.yawave.app.ui.state.SloplessMode
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.WAVE_FPS_OPTIONS
import com.yawave.app.ui.state.WAVE_FPS_VSYNC
import com.yawave.app.ui.state.computeStorageBarSegments
import com.yawave.app.ui.state.formatStorageSizeBytes
import com.yawave.app.ui.state.normalizeWaveFps
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.wave.VibePalette
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt

internal val AccentColorPresets: List<Pair<String, Color>> = listOf(
    ColorExtractor.DEFAULT_ACCENT_HEX to Color(0xFF9B6BFF),
    ColorExtractor.LEGACY_DEFAULT_ACCENT_HEX to Color(0xFFFFDB4D),
    "#1C8EFF" to Color(0xFF1C8EFF),
    "#F73164" to Color(0xFFF73164),
    "#14C9B8" to Color(0xFF14C9B8),
    "#34C759" to Color(0xFF34C759),
    "#F74437" to Color(0xFFF74437),
    "#FF7A00" to Color(0xFFFF7A00),
)

private val SloplessThresholdOptions = listOf(5, 10, 25, 50)
private val DownloadSpeedLimitPresets = listOf(256, 512, 1024, 2048, 5120, 0)
private val ParallelDownloadsPresets = listOf(1, 2, 3, 4)

internal val LocalSettingsSectionNavigator = androidx.compose.runtime.compositionLocalOf<((SettingsSection) -> Unit)?> { null }
internal val LocalInsideOnboarding = androidx.compose.runtime.compositionLocalOf { false }

@Composable
private fun rememberOpenSettingsSection(store: AppStore): (SettingsSection) -> Unit {
    val override = LocalSettingsSectionNavigator.current
    return remember(override, store) {
        { section ->
            if (override != null) override(section) else store.navigate(AppRoute.SettingsDetail(section))
        }
    }
}

internal fun isWaveAppearancePreviewActive(
    fullscreenOpen: Boolean,
    showOnboarding: Boolean,
    insideOnboarding: Boolean,
    splashVisible: Boolean,
): Boolean = !fullscreenOpen && (insideOnboarding || !showOnboarding) && !splashVisible

internal fun shouldShowDesktopSettings(platform: Platform = getPlatform()): Boolean = platform.isDesktop

@Composable
fun SettingsPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val openSection = rememberOpenSettingsSection(store)

    SettingsPageScaffold(
        title = strings.settings,
        showBack = !narrow && state.canBack,
        onBack = store::back,
        narrow = narrow,
        modifier = modifier,
    ) {
        SettingItemRow(
            title = strings.settingsGeneralPlayback,
            onClick = { openSection(SettingsSection.GeneralPlayback) },
        )

        SettingItemRow(
            title = strings.settingsAppearance,
            onClick = { openSection(SettingsSection.Appearance) },
        )

        SettingItemRow(
            title = if (narrow) strings.settingsNavigationBar else strings.settingsSidebarSections,
            onClick = { openSection(SettingsSection.SidebarSections) },
        )

        val enabledNotifCategories = (if (state.notifyNewReleases) 1 else 0) +
            (if (state.notifyConcerts) 1 else 0) +
            (if (state.notifyPodcasts) 1 else 0) +
            (if (state.notifyRecommendations) 1 else 0)
        val notificationsSummary = if (state.notificationsEnabled) {
            strings.settingsNotificationsSummaryEnabled(enabledNotifCategories)
        } else {
            strings.settingsNotificationsSummaryDisabled
        }
        SettingItemRow(
            title = strings.settingsNotifications,
            description = notificationsSummary,
            onClick = { openSection(SettingsSection.Notifications) },
        )

        SettingItemRow(
            title = strings.settingsSystem,
            onClick = { openSection(SettingsSection.System) },
        )

        SettingItemRow(
            title = strings.settingsAddToEnd,
            toggle = true,
            checked = state.addToEnd,
            onClick = { store.setAddToEnd(!state.addToEnd) },
        )

        if (remember { !getPlatform().isMobile }) {
            SettingItemRow(
                title = strings.hotkeys,
                onClick = { store.openModal(ActiveModal.Shortcuts) },
            )
        }

        val isMobilePlatform = remember { getPlatform().isMobile }
        val effectiveOfflineTransport = effectiveOfflineRoomTransport(
            mode = state.offlineRoomTransportMode,
            isMobile = isMobilePlatform,
        )
        val offlineRoomSummary = if (state.offlineRoomEnabled) {
            val transportLabel = when (effectiveOfflineTransport) {
                OfflineRoomTransportMode.WIFI -> "Wi-Fi"
                OfflineRoomTransportMode.BLE -> "Bluetooth LE"
                OfflineRoomTransportMode.REMOTE -> strings.offlineRoomTransportRemote
            }
            "${strings.settingsOfflineRoomSummaryEnabled} · $transportLabel"
        } else {
            strings.settingsOfflineRoomSummaryDisabled
        }
        SettingItemRow(
            title = strings.settingsOfflineRoom,
            description = offlineRoomSummary,
            onClick = { openSection(SettingsSection.OfflineRoom) },
        )

        SettingItemRow(
            title = strings.logout,
            description = state.accountLogin.ifEmpty { state.accountName },
            onClick = onLogout,
        )

        SettingItemRow(
            title = strings.aboutApp,
            description = "${strings.aboutClientBanner} · v${AppBuildInfo.VERSION_NAME}",
            onClick = { store.openModal(ActiveModal.About) },
        )
    }
}

@Composable
fun SettingsDetailPage(
    section: SettingsSection,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val title = when (section) {
        SettingsSection.GeneralPlayback -> strings.settingsGeneralPlayback
        SettingsSection.DjMix -> strings.settingsDjMix
        SettingsSection.Appearance -> strings.settingsAppearance
        SettingsSection.Slopless -> strings.settingsSlopless
        SettingsSection.Censorship -> strings.settingsCensorship
        SettingsSection.SidebarSections -> if (narrow) strings.settingsNavigationBar else strings.settingsSidebarSections
        SettingsSection.Notifications -> strings.settingsNotifications
        SettingsSection.System -> strings.settingsSystem
        SettingsSection.Network -> strings.settingsNetwork
        SettingsSection.Storage -> strings.settingsStorage
        SettingsSection.OfflineRoom -> strings.settingsOfflineRoom
        SettingsSection.DevTools -> strings.settingsDevTools
    }

    SettingsPageScaffold(
        title = title,
        showBack = !narrow,
        onBack = {
            if (state.canBack) store.back() else store.navigate(AppRoute.Settings)
        },
        narrow = narrow,
        maxContentWidth = if (
            section == SettingsSection.DjMix ||
            section == SettingsSection.OfflineRoom ||
            section == SettingsSection.Storage ||
            section == SettingsSection.DevTools
        ) 560.dp else 482.dp,
        modifier = modifier,
    ) {
        when (section) {
            SettingsSection.GeneralPlayback -> GeneralPlaybackSettingsContent(state, store)
            SettingsSection.DjMix -> DjSettingsContent(state = state, store = store)
            SettingsSection.Appearance -> AppearanceSettingsContent(state, store)
            SettingsSection.Slopless -> SloplessSettingsContent(state, store)
            SettingsSection.Censorship -> CensorshipSettingsContent(state, store)
            SettingsSection.SidebarSections -> SidebarSectionsSettingsContent(state, store)
            SettingsSection.Notifications -> NotificationsSettingsContent(state, store)
            SettingsSection.System -> SystemSettingsContent(state, store)
            SettingsSection.Network -> NetworkSettingsContent(state, store)
            SettingsSection.Storage -> StorageSettingsContent(state, store)
            SettingsSection.OfflineRoom -> OfflineRoomSettingsContent(state, store)
            SettingsSection.DevTools -> DevToolsSettingsContent(state, store)
        }
    }
}

@Composable
internal fun GeneralPlaybackSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val openSection = rememberOpenSettingsSection(store)

    SettingItemRow(
        title = strings.settingsDjMix,
        description = strings.settingsDjMixDesc,
        toggle = true,
        checked = state.djMix,
        enabled = !state.crossfade,
        onClick = { store.setDjMix(!state.djMix) },
    )

    SettingItemRow(
        title = strings.settingsDjOpenStudio,
        description = formatDjSettingsStatus(state, strings),
        onClick = { openSection(SettingsSection.DjMix) },
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingItemRow(
            title = strings.settingsCrossfade,
            description = strings.settingsCrossfadeDesc,
            toggle = true,
            checked = state.crossfade,
            enabled = !state.djMix,
            onClick = { store.setCrossfade(!state.crossfade) },
        )
        AnimatedVisibility(
            visible = state.crossfade,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            CrossfadeSecondsSlider(
                value = state.crossfadeSecs,
                onValueChange = store::setCrossfadeSecs,
            )
        }
    }

    SettingItemRow(
        title = strings.settingsNormalizeVolume,
        description = strings.settingsNormalizeVolumeDesc,
        toggle = true,
        checked = state.normalizeVolume,
        onClick = { store.setNormalizeVolume(!state.normalizeVolume) },
    )

    SettingItemRow(
        title = strings.settingsSlopless,
        onClick = { openSection(SettingsSection.Slopless) },
    )

    SettingItemRow(
        title = strings.settingsCensorship,
        onClick = { openSection(SettingsSection.Censorship) },
    )

    CloudSyncSettingsCard(state = state, store = store)
}

@Composable
private fun CloudSyncSettingsCard(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val cloudSync = state.cloudSync
    val cardShape = RoundedCornerShape(16.dp)
    var deviceNameInput by remember(state.cloudSyncDeviceName) {
        mutableStateOf(state.cloudSyncDeviceName)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = strings.cloudSyncSectionTitle,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )

        SettingItemRow(
            title = strings.cloudSyncEnabledTitle,
            description = strings.cloudSyncEnabledSubtitle,
            toggle = true,
            checked = state.cloudSyncEnabled,
            onClick = { store.setCloudSyncEnabled(!state.cloudSyncEnabled) },
        )

        SettingItemRow(
            title = strings.cloudSyncPrivateGroupTitle,
            description = strings.cloudSyncPrivateGroupSubtitle,
            toggle = true,
            checked = state.cloudSyncPrivateGroup,
            enabled = state.cloudSyncEnabled,
            onClick = { store.setCloudSyncPrivateGroup(!state.cloudSyncPrivateGroup) },
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.cloudSyncDeviceNameTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                YaTextField(
                    value = deviceNameInput,
                    onValueChange = { deviceNameInput = it },
                    placeholder = cloudSync.myDeviceTitle.ifBlank { strings.cloudSyncDeviceNamePlaceholder },
                    leadingIcon = null,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                )
                val applyInteraction = remember { MutableInteractionSource() }
                val applyHovered by applyInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            if (applyHovered) colors.controlsColorSecondaryDefaultHovered
                            else colors.controlsColorSecondaryDefaultEnabled,
                        )
                        .hoverable(applyInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = applyInteraction,
                            indication = null,
                            onClick = { store.setCloudSyncDeviceName(deviceNameInput) },
                        )
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.settingsApply,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        SettingItemRow(
            title = strings.cloudSyncReportPlaysTitle,
            description = strings.cloudSyncReportPlaysSubtitle,
            toggle = true,
            checked = state.cloudSyncReportPlays,
            onClick = { store.setCloudSyncReportPlays(!state.cloudSyncReportPlays) },
        )

        // Live status + active device + short ID + Reconnect button
        val statusColor = cloudSyncStatusDotColor(cloudSync.connectionState, colors)
        val statusText = cloudSyncStatusLabel(cloudSync.connectionState, strings)
        val activeDeviceName = cloudSync.activeDevice?.title
            ?.takeIf { it.isNotBlank() }
            ?: if (cloudSync.connectionState == CloudSyncConnectionState.Connected && cloudSync.mode == CloudSyncMode.PrivateGroup) {
                cloudSync.myDeviceTitle.ifBlank { strings.ynisonThisDevice }
            } else {
                "—"
            }
        val shortDeviceId = cloudSync.myDeviceId.take(8).ifBlank { "—" }
        val statusErrorDetail = cloudSync.lastErrorMessage
            ?.takeIf { it.isNotBlank() && cloudSync.connectionState != CloudSyncConnectionState.Connected }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.controlsColorSecondaryDefaultEnabled.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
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
                        text = "${strings.cloudSyncStatusLabel}: $statusText",
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${strings.cloudSyncActiveDeviceLabel}: $activeDeviceName",
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${strings.cloudSyncDeviceIdLabel}: $shortDeviceId",
                    color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    maxLines = 1,
                )
                if (statusErrorDetail != null) {
                    Text(
                        text = statusErrorDetail,
                        color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            StorageActionPill(
                label = strings.ynisonReconnect,
                enabled = state.cloudSyncEnabled,
                destructive = false,
                onClick = store.cloudSyncController::reconnectNow,
            )
        }
    }
}

@Composable
internal fun SystemSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val openSection = rememberOpenSettingsSection(store)
    var languageExpanded by remember { mutableStateOf(false) }
    val languageOptions = remember {
        listOf(
            RadioOption(value = "ru", title = "Русский", description = ""),
            RadioOption(value = "en", title = "English", description = ""),
        )
    }
    val selectedLang = if (state.lang == "en") "en" else "ru"
    val currentLangLabel = languageOptions.firstOrNull { it.value == selectedLang }?.title ?: "Русский"

    val showDesktopSettings = remember { shouldShowDesktopSettings() }
    val lightModeDesc = if (showDesktopSettings && !state.lightMode && state.effectiveLightMode) {
        strings.settingsLightModeActiveByGameMode
    } else {
        strings.settingsLightModeDesc
    }
    SettingItemRow(
        title = strings.settingsLightMode,
        description = lightModeDesc,
        toggle = true,
        checked = state.lightMode,
        onClick = { store.setLightMode(!state.lightMode) },
    )

    if (showDesktopSettings) {
        SettingItemRow(
            title = strings.settingsAutoLightModeGameMode,
            description = strings.settingsAutoLightModeGameModeDesc,
            toggle = true,
            checked = state.autoLightModeInGameMode,
            onClick = { store.setAutoLightModeInGameMode(!state.autoLightModeInGameMode) },
        )
        SettingItemRow(
            title = strings.settingsAutostart,
            description = strings.settingsAutostartDesc,
            toggle = true,
            checked = state.autostart,
            onClick = { store.setAutostart(!state.autostart) },
        )
        SettingItemRow(
            title = strings.settingsRunInBackground,
            description = strings.settingsRunInBackgroundDesc,
            toggle = true,
            checked = state.runInBackground,
            onClick = { store.setRunInBackground(!state.runInBackground) },
        )
    }

    SettingItemRow(
        title = strings.settingsNetwork,
        onClick = { openSection(SettingsSection.Network) },
    )

    SettingItemRow(
        title = strings.settingsStorage,
        description = store.formatStorageSummary(state.storageBreakdown, state.downloadedTracks.size, state.offlineSizeBytes),
        onClick = { openSection(SettingsSection.Storage) },
    )

    SettingItemRow(
        title = strings.settingsNetworkErrorLogs,
        description = strings.settingsNetworkErrorLogsDesc,
        onClick = store::openErrorLogs,
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingItemRow(
            title = strings.settingsInterfaceLanguage,
            description = currentLangLabel,
            expanded = languageExpanded,
            onClick = { languageExpanded = !languageExpanded },
        )
        AnimatedVisibility(
            visible = languageExpanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            SettingRadioGroup(
                title = "",
                options = languageOptions,
                selected = selectedLang,
                onSelect = { code ->
                    store.requestLangChange(code)
                    languageExpanded = false
                },
            )
        }
    }
}

@Composable
internal fun StorageSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors

    LaunchedEffect(state.uid, state.offlineSizeBytes, state.downloadedTracks.size) {
        store.refreshStorageBreakdown()
    }

    val breakdown = state.storageBreakdown
    val effectiveBreakdown = remember(breakdown, state.offlineSizeBytes, state.downloadedTracks.size) {
        breakdown.copy(
            audioBytes = maxOf(breakdown.audioBytes, state.offlineSizeBytes),
            audioFileCount = maxOf(breakdown.audioFileCount, state.downloadedTracks.size),
        )
    }
    val totalBytes = effectiveBreakdown.totalBytes
    val segments = remember(effectiveBreakdown) { computeStorageBarSegments(effectiveBreakdown) }

    val audioColor = colors.controlsColorPrimaryDefaultEnabled
    val photosColor = Color(0xFFFF8A3D)
    val textColor = Color(0xFF2ED8C3)
    val otherColor = Color(0xFF8E96A4)

    fun colorFor(category: AppStorageCategory): Color = when (category) {
        AppStorageCategory.Audio -> audioColor
        AppStorageCategory.Photos -> photosColor
        AppStorageCategory.Text -> textColor
        AppStorageCategory.Other -> otherColor
    }

    val cardShape = RoundedCornerShape(16.dp)

    // Card 1: Visual Storage Overview & Segmented Breakdown
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header: Total size + Refresh button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (breakdown.loading && !breakdown.scanned && totalBytes == 0L) {
                        strings.storageScanning
                    } else {
                        formatStorageSizeBytes(totalBytes)
                    },
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 22.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (breakdown.loading && breakdown.scanned) strings.storageScanning else strings.storageTotalUsed,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            StorageActionPill(
                label = strings.storageRefresh,
                enabled = !breakdown.loading,
                destructive = false,
                onClick = store::refreshStorageBreakdown,
            )
        }

        // Segmented Horizontal Bar
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val barShape = RoundedCornerShape(999.dp)
            if (segments.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(barShape)
                        .background(colors.controlsColorSecondaryDefaultEnabled),
                )
                Text(
                    text = strings.storageEmpty,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(barShape)
                        .background(colors.controlsColorSecondaryDefaultEnabled),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    segments.forEach { segment ->
                        val animatedFraction by animateFloatAsState(
                            targetValue = segment.fraction.coerceAtLeast(0.01f),
                            animationSpec = tween(260),
                        )
                        Box(
                            modifier = Modifier
                                .weight(animatedFraction.coerceAtLeast(0.01f))
                                .fillMaxHeight()
                                .background(colorFor(segment.category)),
                        )
                    }
                }
            }
        }

        // Optional Offline Reserve Quota Indicator
        val quotaBytes = state.offlineWaveSettings.quotaBytes
        if (quotaBytes > 0L && quotaBytes < OFFLINE_RESERVE_UNLIMITED) {
            val quotaFraction by animateFloatAsState(
                targetValue = (state.offlineSizeBytes.toFloat() / quotaBytes.toFloat()).coerceIn(0f, 1f),
                animationSpec = tween(260),
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.storageQuotaUsage,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "${formatStorageSizeBytes(state.offlineSizeBytes)} / ${strings.formatOfflineReserveQuota(quotaBytes)}",
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.controlsColorSecondaryDefaultEnabled),
                ) {
                    if (quotaFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(quotaFraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp))
                                .background(audioColor),
                        )
                    }
                }
            }
        }

        // Category Breakdown Rows
        val visibleCategories = buildList {
            add(AppStorageCategory.Audio)
            add(AppStorageCategory.Photos)
            add(AppStorageCategory.Text)
            if (effectiveBreakdown.otherBytes > 0L) {
                add(AppStorageCategory.Other)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            visibleCategories.forEachIndexed { index, category ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.outlineColorPrimaryDisabled),
                    )
                }
                val bytes = effectiveBreakdown.bytesFor(category)
                val pct = if (totalBytes > 0L && bytes > 0L) {
                    ((bytes.toDouble() / totalBytes.toDouble()) * 100.0).roundToInt().coerceIn(1, 100)
                } else {
                    0
                }
                val title = when (category) {
                    AppStorageCategory.Audio -> strings.storageCategoryAudio
                    AppStorageCategory.Photos -> strings.storageCategoryPhotos
                    AppStorageCategory.Text -> strings.storageCategoryText
                    AppStorageCategory.Other -> strings.storageCategoryOther
                }
                val baseDesc = when (category) {
                    AppStorageCategory.Audio -> strings.storageCategoryAudioDesc
                    AppStorageCategory.Photos -> strings.storageCategoryPhotosDesc
                    AppStorageCategory.Text -> strings.storageCategoryTextDesc
                    AppStorageCategory.Other -> strings.storageCategoryOtherDesc
                }
                val desc = if (category == AppStorageCategory.Audio && state.downloadedTracks.isNotEmpty()) {
                    "$baseDesc • ${strings.tracksCount(state.downloadedTracks.size)}"
                } else {
                    baseDesc
                }
                val canClear = when (category) {
                    AppStorageCategory.Audio -> bytes > 0L ||
                        state.downloadedTracks.isNotEmpty() ||
                        state.downloadingTrackIds.isNotEmpty() ||
                        state.queuedDownloadTrackIds.isNotEmpty()
                    AppStorageCategory.Photos -> bytes > 0L
                    AppStorageCategory.Text -> true
                    AppStorageCategory.Other -> bytes > 0L
                }
                StorageCategoryRow(
                    dotColor = colorFor(category),
                    title = title,
                    description = desc,
                    sizeLabel = formatStorageSizeBytes(bytes),
                    percentLabel = if (totalBytes > 0L) "$pct%" else "",
                    clearLabel = strings.storageClearCategory,
                    clearEnabled = canClear,
                    onClear = { store.clearStorageCategory(category) },
                )
            }
        }

        // Quick Actions Row
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.outlineColorPrimaryDisabled),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasOfflineDownloads = state.downloadedTracks.isNotEmpty() ||
                state.offlineSizeBytes > 0L ||
                state.downloadingTrackIds.isNotEmpty() ||
                state.queuedDownloadTrackIds.isNotEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StorageActionButton(
                    label = strings.storageClearCache,
                    enabled = true,
                    destructive = false,
                    onClick = store::clearCache,
                    modifier = Modifier.weight(1f),
                )
                StorageActionButton(
                    label = strings.offlineClearAll,
                    enabled = hasOfflineDownloads,
                    destructive = true,
                    onClick = store::clearOfflineDownloads,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = strings.storageClearCacheDesc,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    // Section 2: Downloads, Auto-Save & Quota Controls
    SettingSectionGroup(title = strings.storageDownloadsSection) {
        if (!state.hasPlus) {
            val safeShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(safeShape)
                    .background(colors.surfaceColorPrimaryEnabledList)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, safeShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                YaIcon(
                    icon = YaIconId.Exclamation,
                    size = 18.dp,
                    tint = colors.controlsColorPrimaryTextEnabledVariant,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = strings.settingsFreeAccountSafeModeTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = strings.settingsFreeAccountSafeModeDesc,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        SettingItemRow(
            title = strings.settingsAutoDownloadListened,
            description = strings.settingsAutoDownloadListenedDesc,
            toggle = true,
            checked = state.autoDownloadListened,
            onClick = { store.setAutoDownloadListened(!state.autoDownloadListened) },
        )
        SettingItemRow(
            title = strings.settingsAutoLikedDownloads,
            description = strings.settingsOfflineReserveDesc,
            toggle = true,
            checked = state.offlineWaveSettings.autoLikesEnabled,
            enabled = state.uid.isNotBlank(),
            onClick = { store.setAutoLikedDownloads(!state.offlineWaveSettings.autoLikesEnabled) },
        )
        if (!state.hasPlus) {
            Text(
                text = strings.autoDownloadsFreeAccountWarning,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        val reserveQuotaPresets = listOf(
            250_000_000L,
            500_000_000L,
            1_000_000_000L,
            2_000_000_000L,
            4_000_000_000L,
            OFFLINE_RESERVE_UNLIMITED,
        )
        SettingSteppedSlider(
            title = strings.settingsOfflineReserveQuota,
            description = strings.settingsOfflineReserveQuotaDesc,
            options = reserveQuotaPresets.map(strings::formatOfflineReserveQuota),
            selectedIndex = resolveReserveQuotaIndex(state.offlineWaveSettings.quotaBytes, reserveQuotaPresets),
            enabled = state.uid.isNotBlank(),
            onSelect = { idx -> reserveQuotaPresets.getOrNull(idx)?.let(store::setOfflineReserveQuota) },
        )
        SettingSteppedSlider(
            title = strings.settingsDownloadSpeedLimit,
            description = strings.settingsDownloadSpeedLimitDesc,
            options = DownloadSpeedLimitPresets.map(strings::formatDownloadSpeedLimit),
            selectedIndex = resolveDownloadSpeedLimitIndex(state.downloadSpeedLimitKbps),
            onSelect = { idx ->
                DownloadSpeedLimitPresets.getOrNull(idx)?.let(store::setDownloadSpeedLimitKbps)
            },
        )
        val availableParallelPresets = if (state.hasPlus) {
            ParallelDownloadsPresets
        } else {
            ParallelDownloadsPresets.filter { it <= 2 }
        }
        SettingSteppedSlider(
            title = strings.settingsParallelDownloads,
            description = strings.settingsParallelDownloadsDesc,
            options = availableParallelPresets.map(strings::formatParallelDownloads),
            selectedIndex = resolveParallelDownloadsIndex(state.maxParallelDownloads, availableParallelPresets),
            onSelect = { idx ->
                availableParallelPresets.getOrNull(idx)?.let(store::setMaxParallelDownloads)
            },
        )
    }
}

@Composable
private fun StorageCategoryRow(
    dotColor: Color,
    title: String,
    description: String,
    sizeLabel: String,
    percentLabel: String,
    clearLabel: String,
    clearEnabled: Boolean,
    onClear: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = description,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = sizeLabel,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (percentLabel.isNotEmpty()) {
                Text(
                    text = percentLabel,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        StorageActionPill(
            label = clearLabel,
            enabled = clearEnabled,
            destructive = false,
            onClick = onClear,
        )
    }
}

@Composable
private fun StorageActionPill(
    label: String,
    enabled: Boolean,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(999.dp)
    val bg = when {
        !enabled -> colors.controlsColorSecondaryDefaultDisabled
        destructive && hovered -> colors.messageColorErrorTextEnabled.copy(alpha = 0.22f)
        destructive -> colors.messageColorErrorTextEnabled.copy(alpha = 0.14f)
        hovered -> colors.controlsColorSecondaryDefaultHovered
        else -> colors.controlsColorSecondaryDefaultEnabled
    }
    val fg = when {
        !enabled -> colors.controlsColorPrimaryTextDisabled
        destructive -> colors.messageColorErrorTextEnabled
        else -> colors.controlsColorPrimaryTextEnabledVariant
    }

    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .then(
                if (enabled) {
                    Modifier
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun StorageActionButton(
    label: String,
    enabled: Boolean,
    destructive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        !enabled -> colors.controlsColorSecondaryDefaultDisabled
        destructive && hovered -> colors.messageColorErrorTextEnabled.copy(alpha = 0.22f)
        destructive -> colors.messageColorErrorTextEnabled.copy(alpha = 0.14f)
        hovered -> colors.controlsColorSecondaryDefaultHovered
        else -> colors.controlsColorSecondaryDefaultEnabled
    }
    val fg = when {
        !enabled -> colors.controlsColorPrimaryTextDisabled
        destructive -> colors.messageColorErrorTextEnabled
        else -> colors.controlsColorPrimaryTextEnabledVariant
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(
                width = 1.dp,
                color = if (destructive && enabled) {
                    colors.messageColorErrorTextEnabled.copy(alpha = 0.28f)
                } else {
                    colors.outlineColorPrimaryDisabled
                },
                shape = shape,
            )
            .then(
                if (enabled) {
                    Modifier
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AppearanceSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val isMobile = LocalIsMobileLayout.current

    if (isMobile) {
        SettingSectionGroup(title = strings.appearance) {
            SettingRadioGroup(
                title = strings.themeWithMode(state.themeMode),
                options = listOf(
                    RadioOption(
                        value = ThemeMode.System,
                        title = strings.themeSystem,
                        description = "",
                    ),
                    RadioOption(
                        value = ThemeMode.Light,
                        title = strings.themeLight,
                        description = "",
                    ),
                    RadioOption(
                        value = ThemeMode.Dark,
                        title = strings.themeDark,
                        description = "",
                    ),
                ),
                selected = state.themeMode,
                onSelect = store::setThemeMode,
            )
        }
    }

    WaveAppearancePreview(
        state = state,
        store = store,
    )

    SettingSectionGroup(title = strings.settingsColorsGroup) {
        if (state.isNewYearSeason) {
            SettingItemRow(
                title = strings.settingsNewYearTheme,
                description = strings.settingsNewYearThemeDesc,
                toggle = true,
                checked = state.newYearThemeEnabled,
                onClick = { store.setNewYearThemeEnabled(!state.newYearThemeEnabled) },
            )
        }

        SettingItemRow(
            title = strings.settingsTrackColor,
            description = strings.settingsTrackColorDesc,
            toggle = true,
            checked = state.trackColorAccent,
            onClick = { store.setTrackColorAccent(!state.trackColorAccent) },
        )

        AccentColorPicker(
            title = strings.settingsAccentColor,
            applyLabel = strings.settingsApply,
            selectedHex = state.accentColorHex,
            enabled = !state.trackColorAccent,
            onSelectHex = store::setAccentColorHex,
        )
    }

    if (PlatformAppIcon.isSupported) {
        SettingSectionGroup(title = strings.settingsAppIcon) {
            AppIconPicker(
                description = strings.settingsAppIconDesc,
                selected = state.effectiveAppIcon,
                showWinter = state.isNewYearSeason ||
                    state.effectiveAppIcon == AppIconVariant.Winter ||
                    state.appIcon == AppIconVariant.Winter,
                onSelect = store::setAppIcon,
            )
        }
    }

    val isMobilePlatform = remember { getPlatform().isMobile }
    val showDesktopPlayerToggles = !isMobile && !isMobilePlatform
    SettingSectionGroup(title = strings.settingsFullscreenPlayerGroup) {
        if (state.devNewFullscreenPlayer) {
            val fsV2 = state.fullscreenV2Settings
            val stageOptions = remember(strings) {
                listOf(strings.fsV2StageFluidGlass, strings.fsV2StageCinematic)
            }
            SettingChipRow(
                title = strings.fsV2StageStyle,
                options = stageOptions,
                selectedIndex = fsV2.stageStyle.ordinal,
                onSelect = { idx ->
                    FullscreenV2StageStyle.entries.getOrNull(idx)?.let(store::setFullscreenV2StageStyle)
                },
            )

            SettingItemRow(
                title = strings.fsV2LyricsFullscreen,
                description = strings.fsV2LyricsFullscreenDesc,
                toggle = true,
                checked = fsV2.lyricsFullscreen,
                onClick = { store.setFullscreenV2LyricsFullscreen(!fsV2.lyricsFullscreen) },
            )

            if (showDesktopPlayerToggles) {
                SettingItemRow(
                    title = strings.fsV2AutoHideHud,
                    description = strings.fsV2AutoHideHudDesc,
                    toggle = true,
                    checked = fsV2.autoHideHud,
                    onClick = { store.setFullscreenV2AutoHideHud(!fsV2.autoHideHud) },
                )
            }
        } else if (showDesktopPlayerToggles) {
            SettingItemRow(
                title = strings.settingsPlayerBlurredBg,
                description = strings.settingsPlayerBlurredBgDesc,
                toggle = true,
                checked = state.playerBlurredBg,
                onClick = { store.setPlayerBlurredBg(!state.playerBlurredBg) },
            )
        }

        SettingItemRow(
            title = strings.settingsPlayerBeatPulse,
            description = strings.settingsPlayerBeatPulseDesc,
            toggle = true,
            checked = state.playerBeatPulse,
            onClick = { store.setPlayerBeatPulse(!state.playerBeatPulse) },
        )

        if (com.yawave.app.lyrics.PlatformTinyAsrEngine.isRuntimeSupported) {
            val colors = YaWaveTheme.colors
            val lyricsModelState by store.lyricsModelState.collectAsState()
            LaunchedEffect(Unit) {
                com.yawave.app.lyrics.LyricsModelManager.refreshState()
            }
            SettingItemRow(
                title = strings.lyricsAutoSyncTitle,
                description = strings.lyricsAutoSyncDesc,
                toggle = true,
                checked = state.autoSyncLyrics,
                onClick = {
                    val next = !state.autoSyncLyrics
                    store.setAutoSyncLyrics(next)
                    if (next && !com.yawave.app.lyrics.LyricsModelManager.isModelReady()) {
                        store.downloadLyricsSyncModel(syncCurrentAfter = true)
                    }
                },
            )
            val modelDesc = when (val ms = lyricsModelState) {
                is com.yawave.app.lyrics.LyricsModelState.Ready -> strings.lyricsSyncModelReady(formatStorageSizeBytes(ms.sizeBytes))
                is com.yawave.app.lyrics.LyricsModelState.Downloading -> strings.lyricsSyncDownloading((ms.progress * 100f).toInt().coerceIn(0, 99))
                is com.yawave.app.lyrics.LyricsModelState.Unsupported -> strings.lyricsSyncModelUnsupported
                is com.yawave.app.lyrics.LyricsModelState.Error -> "${strings.lyricsSyncFailed} (${ms.message})"
                com.yawave.app.lyrics.LyricsModelState.NotDownloaded -> strings.lyricsSyncModelMissing
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = strings.lyricsSyncModelTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = modelDesc,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                    )
                }
                when (lyricsModelState) {
                    is com.yawave.app.lyrics.LyricsModelState.Downloading -> {
                        StorageActionButton(
                            label = strings.lyricsSyncModelCancel,
                            enabled = true,
                            destructive = false,
                            onClick = store::cancelLyricsSyncModelDownload,
                        )
                    }
                    is com.yawave.app.lyrics.LyricsModelState.Ready -> {
                        StorageActionButton(
                            label = strings.lyricsSyncModelDelete,
                            enabled = true,
                            destructive = true,
                            onClick = store::deleteLyricsSyncModel,
                        )
                    }
                    is com.yawave.app.lyrics.LyricsModelState.Unsupported -> Unit
                    else -> {
                        StorageActionButton(
                            label = strings.lyricsSyncModelDownload,
                            enabled = true,
                            destructive = false,
                            onClick = { store.downloadLyricsSyncModel(syncCurrentAfter = false) },
                        )
                    }
                }
            }
        }

        if (showDesktopPlayerToggles) {
            SettingItemRow(
                title = strings.settingsPlayerCoverShake,
                description = strings.settingsPlayerCoverShakeDesc,
                toggle = true,
                checked = state.playerCoverShake,
                enabled = state.playerBeatPulse,
                onClick = { store.setPlayerCoverShake(!state.playerCoverShake) },
            )
        }

        AnimatedVisibility(
            visible = state.playerBeatPulse,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            PulseSharpnessSlider(
                label = strings.settingsPlayerPulseSharpness,
                value = state.playerPulseSharpness,
                onValueChange = store::setPlayerPulseSharpness,
            )
        }

        SettingItemRow(
            title = strings.settingsMixTransitionAnimation,
            description = strings.settingsMixTransitionAnimationDesc,
            toggle = true,
            checked = state.mixTransitionAnimation,
            onClick = { store.setMixTransitionAnimation(!state.mixTransitionAnimation) },
        )

        if (state.devNewFullscreenPlayer && state.fullscreenV2Settings.stageStyle == FullscreenV2StageStyle.FluidGlass) {
            val availableCoverStyles = remember(state.devFullscreenCoverSpin) {
                CoverTransitionStyle.entries.filter {
                    it != CoverTransitionStyle.Spin || state.devFullscreenCoverSpin
                }
            }
            SettingChipRow(
                title = strings.settingsCoverTransitionStyle,
                description = strings.settingsCoverTransitionStyleDesc,
                options = availableCoverStyles.map { style ->
                    when (style) {
                        CoverTransitionStyle.DepthDissolve -> strings.coverTransitionDepthDissolve
                        CoverTransitionStyle.CinemaWipe -> strings.coverTransitionCinemaWipe
                        CoverTransitionStyle.CoverFlow -> strings.coverTransitionCoverFlow
                        CoverTransitionStyle.Spin -> strings.coverTransitionSpin
                    }
                },
                selectedIndex = availableCoverStyles.indexOf(state.coverTransitionStyle).coerceAtLeast(0),
                onSelect = { idx -> availableCoverStyles.getOrNull(idx)?.let(store::setCoverTransitionStyle) },
            )
        }

        SettingItemRow(
            title = strings.settingsPlayerVideoClips,
            description = strings.settingsPlayerVideoClipsDesc,
            toggle = true,
            checked = state.playerVideoClips,
            onClick = { store.setPlayerVideoClips(!state.playerVideoClips) },
        )
    }

    SettingSectionGroup(title = strings.settingsMyWaveScreenGroup) {
        SettingItemRow(
            title = strings.settingsWaveAuraPulse,
            description = strings.settingsWaveAuraPulseDesc,
            toggle = true,
            checked = state.waveAuraPulse,
            enabled = true,
            onClick = { store.setWaveAuraPulse(!state.waveAuraPulse) },
        )

        AnimatedVisibility(
            visible = state.waveAuraPulse,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            PulseSharpnessSlider(
                label = strings.settingsPlayerPulseSharpness,
                value = state.playerPulseSharpness,
                onValueChange = store::setPlayerPulseSharpness,
            )
        }

        SettingItemRow(
            title = strings.settingsWaveVideoClips,
            description = strings.settingsWaveVideoClipsDesc,
            toggle = true,
            checked = state.waveVideoClips,
            onClick = { store.setWaveVideoClips(!state.waveVideoClips) },
        )

        SettingItemRow(
            title = strings.settingsWaveTrackCover,
            description = strings.settingsWaveTrackCoverDesc,
            toggle = true,
            checked = state.waveTrackCover,
            onClick = { store.setWaveTrackCover(!state.waveTrackCover) },
        )

        val selectedWaveFpsIndex = WAVE_FPS_OPTIONS.indexOf(normalizeWaveFps(state.waveFps))
        SettingChipRow(
            title = strings.settingsWaveFps,
            description = strings.settingsWaveFpsDesc,
            options = WAVE_FPS_OPTIONS.map { fps ->
                if (fps == WAVE_FPS_VSYNC) strings.settingsWaveFpsVsync else "$fps"
            },
            selectedIndex = selectedWaveFpsIndex,
            onSelect = { idx ->
                WAVE_FPS_OPTIONS.getOrNull(idx)?.let(store::setWaveFps)
            },
        )
    }
}

@Composable
private fun WaveAppearancePreview(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val accentColor = colors.controlsColorPrimaryDefaultEnabled
    val previewRgb = remember(
        state.trackColorAccent,
        state.accentColorHex,
        state.player.currentTrack?.color,
        accentColor,
    ) {
        if (state.trackColorAccent) {
            state.player.currentTrack?.color ?: state.activeWaveColor ?: RgbColor(
                r = (accentColor.red * 255f).toInt().coerceIn(0, 255),
                g = (accentColor.green * 255f).toInt().coerceIn(0, 255),
                b = (accentColor.blue * 255f).toInt().coerceIn(0, 255),
            )
        } else {
            RgbColor(
                r = (accentColor.red * 255f).toInt().coerceIn(0, 255),
                g = (accentColor.green * 255f).toInt().coerceIn(0, 255),
                b = (accentColor.blue * 255f).toInt().coerceIn(0, 255),
            )
        }
    }
    val showCover = state.waveTrackCover && !state.player.currentTrack?.cover.isNullOrBlank()
    val previewBg = when {
        state.isNewYearThemeActive && !showCover -> WinterPalette.DarkBaseBg
        YaWaveTheme.isDark -> Color(0xFF0A0A0C)
        else -> Color(0xFF141418)
    }
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .clip(shape)
            .background(previewBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, shape),
    ) {
        if (showCover) {
            CoverImage(
                url = state.player.currentTrack?.cover,
                size = 360.dp,
                cornerRadius = 0.dp,
                requestPx = 400,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f)),
            )
            if (state.waveAuraPulse && !state.effectiveLightMode) {
                BeatAuraCanvas(
                    baseColor = state.player.currentTrack?.color ?: previewRgb,
                    bassLevelProvider = { 0.45f },
                    timeSecProvider = { 0f },
                    centerXFraction = 0.5f,
                    centerYFraction = 0.52f,
                    intensity = 0.58f,
                    isWinter = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            val insideOnboarding = LocalInsideOnboarding.current
            val previewActive = isWaveAppearancePreviewActive(
                fullscreenOpen = state.player.fullscreenOpen,
                showOnboarding = state.showOnboarding,
                insideOnboarding = insideOnboarding,
                splashVisible = LocalSplashVisible.current,
            )
            OriginalWaveVibeCanvas(
                accentRgb = previewRgb,
                isPlaying = !state.effectiveLightMode,
                likePulseCount = 0,
                beatSharpnessPercent = state.playerPulseSharpness,
                beatReactive = state.waveAuraPulse && !state.effectiveLightMode,
                centerXFraction = 0.5f,
                centerYFraction = 0.52f,
                active = previewActive,
                paletteOverride = if (state.isNewYearThemeActive) VibePalette.winterFromRgb(previewRgb) else null,
                lightMode = state.effectiveLightMode,
                targetFps = state.waveFps,
                modifier = Modifier.fillMaxSize(),
            )
            if (state.isNewYearThemeActive) {
                WinterSnowOverlay(
                    animate = state.waveMotion,
                    smoothMotion = state.smoothMotion,
                    active = previewActive,
                    darkTheme = true,
                    flakeCount = 20,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Subtle label badge in top-left corner
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .clip(RoundedCornerShape(100.dp))
                .background(Color.Black.copy(alpha = 0.42f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = strings.wavePreviewLabel,
                color = Color.White.copy(alpha = 0.86f),
                fontSize = typo.fontSizeLabelXs,
                fontWeight = FontWeight.Medium,
            )
        }

        // Center "My Wave" preview emblem
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(RoundedCornerShape(100.dp))
                .background(Color.Black.copy(alpha = 0.28f))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable {
                    if (state.player.currentTrack != null) {
                        store.togglePlayPause()
                    } else {
                        store.playWave()
                    }
                }
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YaIcon(
                icon = if (state.player.isPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                size = 18.dp,
                tint = Color.White,
            )
            Text(
                text = strings.myWave,
                fontFamily = typo.headlineFontFamily,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SloplessSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current

    SettingItemRow(
        title = strings.settingsSloplessDetectAi,
        description = strings.settingsSloplessDetectAiDesc,
        toggle = true,
        checked = state.sloplessEnabled,
        onClick = { store.setSloplessEnabled(!state.sloplessEnabled) },
    )

    SettingItemRow(
        title = strings.settingsSloplessBlockAi,
        description = strings.settingsSloplessBlockAiDesc,
        toggle = true,
        checked = state.sloplessBlockEnabled,
        enabled = state.sloplessEnabled,
        onClick = { store.setSloplessBlockEnabled(!state.sloplessBlockEnabled) },
    )

    SettingItemRow(
        title = strings.settingsSloplessHideFromLists,
        description = strings.settingsSloplessHideFromListsDesc,
        toggle = true,
        checked = state.sloplessHideFromLists,
        enabled = state.sloplessEnabled,
        onClick = { store.setSloplessHideFromLists(!state.sloplessHideFromLists) },
    )

    AnimatedVisibility(
        visible = state.sloplessEnabled,
        enter = expandVertically(tween(220)) + fadeIn(tween(220)),
        exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            SettingRadioGroup(
                title = strings.settingsSloplessMode,
                options = listOf(
                    RadioOption(
                        value = SloplessMode.Balanced,
                        title = strings.settingsSloplessModeBalanced,
                        description = strings.settingsSloplessModeBalancedDesc,
                    ),
                    RadioOption(
                        value = SloplessMode.Paranoid,
                        title = strings.settingsSloplessModeParanoid,
                        description = strings.settingsSloplessModeParanoidDesc,
                    ),
                    RadioOption(
                        value = SloplessMode.TrackOnly,
                        title = strings.settingsSloplessModeTrackOnly,
                        description = strings.settingsSloplessModeTrackOnlyDesc,
                    ),
                ),
                selected = state.sloplessMode,
                onSelect = store::setSloplessMode,
            )

            AnimatedVisibility(
                visible = state.sloplessMode == SloplessMode.Balanced,
                enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
            ) {
                val selectedThresholdIndex = SloplessThresholdOptions.indexOf(state.sloplessArtistThreshold)
                    .let { if (it >= 0) it else 1 }

                SettingChipRow(
                    title = strings.settingsSloplessArtistThreshold,
                    options = SloplessThresholdOptions.map { "$it%" },
                    selectedIndex = selectedThresholdIndex,
                    onSelect = { idx ->
                        SloplessThresholdOptions.getOrNull(idx)?.let(store::setSloplessArtistThreshold)
                    },
                )
            }
        }
    }
}

private const val FCK_CENSOR_SUBMIT_TRACK_URL = "https://github.com/Kajitsy/FckCensorData/issues/new/choose"

@Composable
internal fun CensorshipSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val uriHandler = LocalUriHandler.current

    SettingItemRow(
        title = strings.settingsAllowExplicit,
        description = strings.settingsAllowExplicitDesc,
        toggle = true,
        checked = state.allowExplicit,
        onClick = { store.setAllowExplicit(!state.allowExplicit) },
    )

    SettingItemRow(
        title = strings.settingsUncensoredTracks,
        description = strings.settingsUncensoredTracksDesc,
        toggle = true,
        checked = state.uncensoredTracks,
        onClick = { store.setUncensoredTracks(!state.uncensoredTracks) },
    )

    SettingItemRow(
        title = strings.settingsCensorshipAddTrackToDb,
        description = strings.settingsCensorshipAddTrackToDbDesc,
        onClick = { runCatching { uriHandler.openUri(FCK_CENSOR_SUBMIT_TRACK_URL) } },
    )

    SettingItemRow(
        title = strings.settingsExportLocalReplacements,
        description = strings.settingsExportLocalReplacementsDesc,
        enabled = state.uncensoredTracks,
        onClick = store::exportLocalReplacements,
    )

    SettingItemRow(
        title = strings.settingsImportLocalReplacements,
        description = strings.settingsImportLocalReplacementsDesc,
        enabled = state.uncensoredTracks,
        onClick = store::importLocalReplacements,
    )
}

@Composable
internal fun SidebarSectionsSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current

    SettingItemRow(
        title = strings.navTrends,
        toggle = true,
        checked = !state.hideNavTrends,
        onClick = { store.setHideNavTrends(!state.hideNavTrends) },
    )

    SettingItemRow(
        title = strings.navConcerts,
        toggle = true,
        checked = !state.hideNavConcerts,
        onClick = { store.setHideNavConcerts(!state.hideNavConcerts) },
    )

    SettingItemRow(
        title = strings.navNonMusic,
        toggle = true,
        checked = !state.hideNavNonMusic,
        onClick = { store.setHideNavNonMusic(!state.hideNavNonMusic) },
    )
}

@Composable
internal fun NetworkSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    var proxyInput by remember(state.bypass451CustomUrl) {
        mutableStateOf(state.bypass451CustomUrl)
    }

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        SettingItemRow(
            title = strings.settingsOfflineMode,
            description = strings.settingsOfflineModeDesc,
            toggle = true,
            checked = state.offlineMode,
            onClick = { store.setOfflineMode(!state.offlineMode) },
        )

        SettingItemRow(
            title = strings.settingsNetworkBypass451,
            description = strings.settingsNetworkBypass451Desc,
            toggle = true,
            checked = state.bypass451,
            onClick = { store.setBypass451(!state.bypass451) },
        )

        AnimatedVisibility(
            visible = state.bypass451,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SettingRadioGroup(
                    title = strings.settingsNetworkProxySource,
                    options = listOf(
                        RadioOption(
                            value = Bypass451Mode.BuiltIn,
                            title = strings.settingsNetworkProxyBuiltIn,
                            description = strings.settingsNetworkProxyBuiltInDesc,
                            caption = strings.settingsNetworkProxySharedIpWarning,
                        ),
                        RadioOption(
                            value = Bypass451Mode.Custom,
                            title = strings.settingsNetworkProxyCustom,
                            description = strings.settingsNetworkProxyCustomDesc,
                        ),
                    ),
                    selected = state.bypass451Mode,
                    onSelect = store::setBypass451Mode,
                )

                AnimatedVisibility(
                    visible = state.bypass451Mode == Bypass451Mode.Custom,
                    enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        YaTextField(
                            value = proxyInput,
                            onValueChange = { proxyInput = it },
                            placeholder = strings.settingsNetworkProxyPlaceholder,
                            leadingIcon = null,
                            height = 38.dp,
                            modifier = Modifier.weight(1f),
                        )

                        val applyInteraction = remember { MutableInteractionSource() }
                        val applyHovered by applyInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(
                                    if (applyHovered) colors.controlsColorSecondaryDefaultHovered
                                    else colors.controlsColorSecondaryDefaultEnabled,
                                )
                                .hoverable(applyInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = applyInteraction,
                                    indication = null,
                                    onClick = { store.setBypass451CustomUrl(proxyInput) },
                                )
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.settingsApply,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OfflineRoomSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val isMobilePlatform = remember { getPlatform().isMobile }
    val syncState by store.syncRoomController.state.collectAsState()

    SettingItemRow(
        title = strings.offlineRoomEnableTitle,
        description = strings.offlineRoomEnableDesc,
        toggle = true,
        checked = state.offlineRoomEnabled,
        onClick = { store.setOfflineRoomEnabled(!state.offlineRoomEnabled) },
    )

    AnimatedVisibility(
        visible = state.offlineRoomEnabled,
        enter = expandVertically(tween(220)) + fadeIn(tween(220)),
        exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
    ) {
        val showActiveRoomFirst = syncState.isActive || syncState.pendingManualWifi != null
        Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
            if (showActiveRoomFirst) {
                SyncRoomControlsContent(
                    store = store,
                    uiState = state,
                    showBluetoothSliderInTelemetry = false,
                )
            }

            SettingSectionGroup(title = strings.offlineRoomTransportTitle) {
                val transportOptions = if (isMobilePlatform) {
                    listOf(
                        OfflineRoomTransportMode.WIFI to strings.offlineRoomTransportWifi,
                        OfflineRoomTransportMode.BLE to strings.offlineRoomTransportBle,
                        OfflineRoomTransportMode.REMOTE to strings.offlineRoomTransportRemote,
                    )
                } else {
                    listOf(
                        OfflineRoomTransportMode.WIFI to strings.offlineRoomTransportWifi,
                        OfflineRoomTransportMode.REMOTE to strings.offlineRoomTransportRemote,
                    )
                }
                val effectiveTransport = effectiveOfflineRoomTransport(
                    mode = state.offlineRoomTransportMode,
                    isMobile = isMobilePlatform,
                )
                val selectedTransportIndex = transportOptions
                    .indexOfFirst { it.first == effectiveTransport }
                    .coerceAtLeast(0)
                SettingChipRow(
                    title = "",
                    description = if (isMobilePlatform) {
                        strings.offlineRoomTransportDesc
                    } else {
                        strings.offlineRoomTransportDesktopNote
                    },
                    options = transportOptions.map { it.second },
                    selectedIndex = selectedTransportIndex,
                    onSelect = { idx ->
                        val mode = transportOptions.getOrNull(idx)?.first ?: OfflineRoomTransportMode.WIFI
                        store.setOfflineRoomTransportMode(mode)
                    },
                )
            }

            if (!showActiveRoomFirst) {
                SyncRoomControlsContent(
                    store = store,
                    uiState = state,
                    showBluetoothSliderInTelemetry = false,
                )
            }

            SettingSectionGroup(title = strings.offlineRoomPermissionsSectionTitle) {
                Text(
                    text = strings.offlineRoomPermissionsSectionDesc,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )

                val permissionModes = listOf(
                    GuestPermissionMode.ASK to strings.offlineRoomPermModeAsk,
                    GuestPermissionMode.ALLOW to strings.offlineRoomPermModeAllow,
                    GuestPermissionMode.DENY to strings.offlineRoomPermModeDeny,
                )
                val permissionOptions = permissionModes.map { it.second }
                val permissionRows = listOf(
                    Triple(
                        strings.offlineRoomPermPausePlay,
                        state.offlineRoomGuestPermissions.pausePlay,
                        store::setOfflineRoomPausePlayPermission,
                    ),
                    Triple(
                        strings.offlineRoomPermSeek,
                        state.offlineRoomGuestPermissions.seek,
                        store::setOfflineRoomSeekPermission,
                    ),
                    Triple(
                        strings.offlineRoomPermSkip,
                        state.offlineRoomGuestPermissions.skip,
                        store::setOfflineRoomSkipPermission,
                    ),
                    Triple(
                        strings.offlineRoomPermQueue,
                        state.offlineRoomGuestPermissions.queue,
                        store::setOfflineRoomQueuePermission,
                    ),
                )

                permissionRows.forEach { (label, currentMode, onSelectMode) ->
                    val selectedIndex = permissionModes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
                    SettingChipRow(
                        title = label,
                        options = permissionOptions,
                        selectedIndex = selectedIndex,
                        onSelect = { idx ->
                            permissionModes.getOrNull(idx)?.first?.let(onSelectMode)
                        },
                    )
                }
            }

            OfflineRoomBluetoothOffsetSlider(
                title = strings.offlineRoomBluetoothOffsetTitle,
                description = strings.offlineRoomBluetoothOffsetDesc,
                valueMs = state.offlineRoomBluetoothOffsetMs,
                lang = state.lang,
                onValueChange = store::setOfflineRoomBluetoothOffsetMs,
            )
        }
    }
}

@Composable
private fun OfflineRoomBluetoothOffsetSlider(
    title: String,
    description: String,
    valueMs: Long,
    lang: String,
    onValueChange: (Long) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val minValue = -300L
    val maxValue = 300L
    val stepMs = 10L
    val clamped = valueMs.coerceIn(minValue, maxValue)
    val fraction = (clamped - minValue).toFloat() / (maxValue - minValue).toFloat()
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)
    val msUnit = if (lang == "en") "ms" else "мс"
    val resetLabel = if (lang == "en") "Reset" else "Сброс"

    fun formatOffset(ms: Long): String = if (ms > 0L) "+$ms $msUnit" else "$ms $msUnit"

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (description.isNotEmpty()) {
                    Text(
                        text = description,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = formatOffset(clamped),
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (clamped != 0L) {
                    Text(
                        text = resetLabel,
                        color = colors.controlsColorPrimaryDefaultEnabled,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { currentOnChange(0L) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        SettingsSliderTrack(
            fraction = fraction,
            onFractionChange = { frac ->
                val raw = minValue + frac * (maxValue - minValue)
                val stepped = ((raw / stepMs.toFloat()).roundToInt() * stepMs).coerceIn(minValue, maxValue)
                if (stepped != currentValue) {
                    currentOnChange(stepped)
                }
            },
            pointerInputKey = minValue to maxValue,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "-300 $msUnit",
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "0 $msUnit",
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "+300 $msUnit",
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun SettingsPageScaffold(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    narrow: Boolean,
    modifier: Modifier = Modifier,
    maxContentWidth: Dp = 482.dp,
    content: @Composable () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val lightMode = LocalLightMode.current
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val scrollState = rememberRestorableScrollState("settings:$title")

    if (narrow) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    start = 16.dp,
                    top = topOverlay + 12.dp,
                    end = 16.dp,
                    bottom = bottomOverlay + 32.dp,
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                content()
            }
        }
        return
    }

    val canScrollBackward by remember { derivedStateOf { scrollState.value > 0 } }
    val canScrollForward by remember {
        derivedStateOf { scrollState.maxValue > 0 && scrollState.value < scrollState.maxValue }
    }
    val topBlurFactor by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "settingsTopBlurFactor",
    )
    val bottomBlurFactor by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "settingsBottomBlurFactor",
    )
    val desktopHeaderHeight = 76.dp
    val baseBg = colors.backgroundColorPrimaryEnabledContent

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = desktopHeaderHeight + 20.dp,
                    bottomHeight = 36.dp,
                    topMaxRadius = 20.dp * topBlurFactor,
                    bottomMaxRadius = 18.dp * bottomBlurFactor,
                    enabled = !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                )
                .verticalScroll(scrollState)
                .padding(
                    start = 24.dp,
                    top = desktopHeaderHeight + 16.dp,
                    end = 24.dp,
                    bottom = 40.dp,
                ),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = maxContentWidth)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                content()
            }
        }

        Row(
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
                .padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (showBack) {
                YaCircleButton(
                    icon = YaIconId.ArrowLeftSmall,
                    onClick = onBack,
                    size = 32.dp,
                    iconSize = 16.dp,
                    contentDescription = strings.back,
                )
            }
            Text(
                text = title,
                fontFamily = typo.headlineFontFamily,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeHeadlineXl,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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

@Composable
internal fun NotificationsSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val isIos = remember { getPlatform().isIos }
    val isDesktop = remember { shouldShowDesktopSettings() }

    LaunchedEffect(Unit) {
        store.refreshNotificationPermission()
    }

    SettingSectionGroup(title = strings.settingsNotificationsMainGroup) {
        SettingItemRow(
            title = strings.settingsNotificationsMasterTitle,
            description = strings.settingsNotificationsMasterDesc,
            toggle = true,
            checked = state.notificationsEnabled,
            onClick = { store.setNotificationsEnabled(!state.notificationsEnabled) },
        )

        if (state.notificationPermissionState == NotificationPermissionState.Denied) {
            SettingItemRow(
                title = strings.settingsNotificationsPermissionDeniedTitle,
                description = strings.settingsNotificationsPermissionDeniedDesc,
                onClick = store::openNotificationSystemSettings,
            )
        } else if (
            state.notificationsEnabled &&
            state.notificationPermissionState == NotificationPermissionState.NotDetermined
        ) {
            SettingItemRow(
                title = strings.settingsNotificationsGrantPermission,
                description = strings.settingsNotificationsGrantPermissionDesc,
                onClick = { store.setNotificationsEnabled(true) },
            )
        }

        if (isIos) {
            SettingItemRow(
                title = strings.settingsNotificationsIosSideloadTitle,
                description = strings.settingsNotificationsIosSideloadDesc,
                enabled = false,
                onClick = {},
            )
        }
    }

    SettingSectionGroup(title = strings.settingsNotificationsCategoriesGroup) {
        SettingItemRow(
            title = strings.settingsNotifNewReleases,
            description = strings.settingsNotifNewReleasesDesc,
            toggle = true,
            checked = state.notifyNewReleases,
            enabled = state.notificationsEnabled,
            onClick = { store.setNotifyNewReleases(!state.notifyNewReleases) },
        )

        Box(modifier = Modifier.padding(start = 16.dp)) {
            SettingItemRow(
                title = strings.settingsNotifFavoriteArtistsOnly,
                description = strings.settingsNotifFavoriteArtistsOnlyDesc,
                toggle = true,
                checked = state.notifyReleasesFavoriteArtistsOnly,
                enabled = state.notificationsEnabled && state.notifyNewReleases,
                onClick = { store.setNotifyReleasesFavoriteArtistsOnly(!state.notifyReleasesFavoriteArtistsOnly) },
            )
        }

        SettingItemRow(
            title = strings.settingsNotifConcerts,
            description = strings.settingsNotifConcertsDesc,
            toggle = true,
            checked = state.notifyConcerts,
            enabled = state.notificationsEnabled,
            onClick = { store.setNotifyConcerts(!state.notifyConcerts) },
        )

        SettingItemRow(
            title = strings.settingsNotifPodcasts,
            description = strings.settingsNotifPodcastsDesc,
            toggle = true,
            checked = state.notifyPodcasts,
            enabled = state.notificationsEnabled,
            onClick = { store.setNotifyPodcasts(!state.notifyPodcasts) },
        )

        SettingItemRow(
            title = strings.settingsNotifRecommendations,
            description = strings.settingsNotifRecommendationsDesc,
            toggle = true,
            checked = state.notifyRecommendations,
            enabled = state.notificationsEnabled,
            onClick = { store.setNotifyRecommendations(!state.notifyRecommendations) },
        )
    }

    if (isDesktop) {
        SettingSectionGroup(title = strings.settingsNotificationsPlaybackGroup) {
            SettingItemRow(
                title = strings.settingsNotifTrackSwitch,
                description = strings.settingsNotifTrackSwitchDesc,
                toggle = true,
                checked = state.notifyTrackSwitch,
                onClick = { store.setNotifyTrackSwitch(!state.notifyTrackSwitch) },
            )
        }
    }
}

@Composable
internal fun DevToolsSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val platformContext = LocalPlatformContext.current
    val guardState by store.api.protectionGuard.state.collectAsState()
    val audioStateFlow = store.audioPlayer?.state
    val audioState = audioStateFlow?.collectAsState()?.value

    LaunchedEffect(Unit) {
        store.refreshNotificationPermission()
    }

    // 1. Notifications (Schedule & Checks)
    SettingSectionGroup(title = strings.settingsDevToolsNotifGroup) {
        val intervalOptions = remember(strings) {
            NOTIFICATION_CHECK_INTERVAL_OPTIONS.map { mins ->
                strings.settingsNotificationsIntervalOption(mins / 60)
            }
        }
        val selectedIntervalIndex = NOTIFICATION_CHECK_INTERVAL_OPTIONS
            .indexOf(state.notificationsCheckIntervalMinutes)
            .coerceAtLeast(0)

        SettingChipRow(
            title = strings.settingsNotificationsIntervalTitle,
            description = strings.settingsNotificationsIntervalDesc,
            options = intervalOptions,
            selectedIndex = selectedIntervalIndex,
            onSelect = { idx ->
                NOTIFICATION_CHECK_INTERVAL_OPTIONS.getOrNull(idx)?.let { mins ->
                    store.setNotificationsCheckIntervalMinutes(mins)
                }
            },
        )

        SettingItemRow(
            title = strings.settingsNotificationsCheckNow,
            description = if (state.notificationsChecking) {
                strings.settingsNotificationsChecking
            } else {
                state.notificationsLastCheckResult.orEmpty()
            },
            enabled = !state.notificationsChecking,
            onClick = { store.checkNotificationsNow(silent = false) },
        )

        SettingItemRow(
            title = strings.settingsNotificationsSendTest,
            description = strings.settingsNotificationsSendTestDesc,
            onClick = store::sendTestNotification,
        )

        SettingItemRow(
            title = strings.settingsDevToolsResetSeen,
            description = strings.settingsDevToolsResetSeenDesc,
            onClick = store::resetNotificationSeenState,
        )

        val enabledCategories = (if (state.notifyNewReleases) 1 else 0) +
            (if (state.notifyConcerts) 1 else 0) +
            (if (state.notifyPodcasts) 1 else 0) +
            (if (state.notifyRecommendations) 1 else 0)
        SettingItemRow(
            title = "Telemetry",
            description = "enabled=${state.notificationsEnabled}, perm=${state.notificationPermissionState.name}, categories=$enabledCategories, last=${state.notificationsLastCheckResult ?: "—"}",
            enabled = false,
            onClick = {},
        )
    }

    // 2. Debug Overrides
    SettingSectionGroup(title = strings.settingsDevToolsOverridesGroup) {
        val nyOptions = remember(strings) {
            listOf(
                strings.settingsDevToolsForceNewYearAuto,
                strings.settingsDevToolsForceNewYearOn,
                strings.settingsDevToolsForceNewYearOff,
            )
        }
        val nySelected = when (state.devForceNewYearTheme) {
            null -> 0
            true -> 1
            false -> 2
        }
        SettingChipRow(
            title = strings.settingsDevToolsForceNewYear,
            description = strings.settingsDevToolsForceNewYearDesc,
            options = nyOptions,
            selectedIndex = nySelected,
            onSelect = { idx ->
                store.setDevForceNewYearTheme(
                    when (idx) {
                        1 -> true
                        2 -> false
                        else -> null
                    },
                )
            },
        )

        val plusOptions = remember(strings) {
            listOf(
                strings.settingsDevToolsForceNewYearAuto,
                strings.settingsDevToolsPlusOn,
                strings.settingsDevToolsPlusOff,
            )
        }
        val plusSelected = when (state.devForceHasPlus) {
            null -> 0
            true -> 1
            false -> 2
        }
        SettingChipRow(
            title = strings.settingsDevToolsForcePlus,
            description = strings.settingsDevToolsForcePlusDesc,
            options = plusOptions,
            selectedIndex = plusSelected,
            onSelect = { idx ->
                store.setDevForceHasPlus(
                    when (idx) {
                        1 -> true
                        2 -> false
                        else -> null
                    },
                )
            },
        )

        SettingItemRow(
            title = strings.settingsDevToolsPerfOverlay,
            description = strings.settingsDevToolsPerfOverlayDesc,
            toggle = true,
            checked = state.devShowPerfOverlay,
            onClick = { store.setDevShowPerfOverlay(!state.devShowPerfOverlay) },
        )

        SettingItemRow(
            title = strings.settingsDevToolsDisableBlur,
            description = strings.settingsDevToolsDisableBlurDesc,
            toggle = true,
            checked = state.devDisableProgressiveBlur,
            onClick = { store.setDevDisableProgressiveBlur(!state.devDisableProgressiveBlur) },
        )

        SettingItemRow(
            title = strings.settingsDevToolsFullscreenCoverSpin,
            description = strings.settingsDevToolsFullscreenCoverSpinDesc,
            toggle = true,
            checked = state.devFullscreenCoverSpin,
            onClick = { store.setDevFullscreenCoverSpin(!state.devFullscreenCoverSpin) },
        )

        SettingItemRow(
            title = strings.settingsDevToolsFullscreenCoverSpinAttachedControls,
            description = strings.settingsDevToolsFullscreenCoverSpinAttachedControlsDesc,
            toggle = true,
            checked = state.devFullscreenCoverSpinAttachedControls,
            enabled = state.devFullscreenCoverSpin,
            onClick = { store.setDevFullscreenCoverSpinAttachedControls(!state.devFullscreenCoverSpinAttachedControls) },
        )

        SettingItemRow(
            title = strings.settingsDevNewFullscreenPlayer,
            description = strings.settingsDevNewFullscreenPlayerDesc,
            toggle = true,
            checked = state.devNewFullscreenPlayer,
            onClick = { store.setDevNewFullscreenPlayer(!state.devNewFullscreenPlayer) },
        )

        SettingItemRow(
            title = strings.settingsDevToolsReopenOnboarding,
            description = strings.settingsDevToolsReopenOnboardingDesc,
            onClick = store::reopenOnboarding,
        )

        val colors = YaWaveTheme.colors
        var relayUrlInput by remember(state.devSyncRelayUrl) {
            mutableStateOf(state.devSyncRelayUrl)
        }
        var relayApiKeyInput by remember(state.devSyncRelayApiKey) {
            mutableStateOf(state.devSyncRelayApiKey)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.settingsDevToolsSyncRelayUrlTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = strings.settingsDevToolsSyncRelayUrlDesc,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                YaTextField(
                    value = relayUrlInput,
                    onValueChange = { relayUrlInput = it },
                    placeholder = com.yawave.app.sync.relay.DEFAULT_SYNC_RELAY_URL,
                    leadingIcon = null,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                )
                val applyUrlInteraction = remember { MutableInteractionSource() }
                val applyUrlHovered by applyUrlInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            if (applyUrlHovered) colors.controlsColorSecondaryDefaultHovered
                            else colors.controlsColorSecondaryDefaultEnabled,
                        )
                        .hoverable(applyUrlInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = applyUrlInteraction,
                            indication = null,
                            onClick = { store.setDevSyncRelayUrl(relayUrlInput) },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.settingsApply,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                val resetUrlInteraction = remember { MutableInteractionSource() }
                val resetUrlHovered by resetUrlInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            if (resetUrlHovered) colors.controlsColorSecondaryDefaultHovered
                            else colors.controlsColorSecondaryDefaultEnabled,
                        )
                        .hoverable(resetUrlInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = resetUrlInteraction,
                            indication = null,
                            onClick = {
                                relayUrlInput = ""
                                store.setDevSyncRelayUrl("")
                            },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.settingsDevToolsSyncRelayReset,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.settingsDevToolsSyncRelayApiKeyTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = strings.settingsDevToolsSyncRelayApiKeyDesc,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                YaTextField(
                    value = relayApiKeyInput,
                    onValueChange = { relayApiKeyInput = it },
                    placeholder = strings.settingsDevToolsSyncRelayApiKeyPlaceholder,
                    leadingIcon = null,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                )
                val applyKeyInteraction = remember { MutableInteractionSource() }
                val applyKeyHovered by applyKeyInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            if (applyKeyHovered) colors.controlsColorSecondaryDefaultHovered
                            else colors.controlsColorSecondaryDefaultEnabled,
                        )
                        .hoverable(applyKeyInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = applyKeyInteraction,
                            indication = null,
                            onClick = { store.setDevSyncRelayApiKey(relayApiKeyInput) },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.settingsApply,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    // 3. Runtime Diagnostics & Actions
    SettingSectionGroup(title = strings.settingsDevToolsDiagnosticsGroup) {
        val platformName = remember { getPlatform().name }
        SettingItemRow(
            title = "App & Platform",
            description = "v${AppBuildInfo.VERSION_NAME} (${AppBuildInfo.VERSION_CODE}) · $platformName",
            enabled = false,
            onClick = {},
        )

        val tierLabel = if (state.devForceHasPlus != null) {
            "${state.subscriptionTier} (override)"
        } else {
            "${state.subscriptionTier}"
        }
        SettingItemRow(
            title = "Account & Protection",
            description = "UID ${state.uid.ifBlank { "—" }}, tier=$tierLabel, offline=${state.offlineMode}, guard=${guardState.activeEvent}, rateLimits=${guardState.consecutiveRateLimits}",
            enabled = false,
            onClick = {},
        )

        SettingItemRow(
            title = "Ynison Cloud Sync",
            description = "state=${state.cloudSync.connectionState}, device=${state.cloudSync.myDeviceId.take(10)}, active=${state.cloudSync.activeDevice?.title ?: "—"}, devices=${state.cloudSync.devices.size}, simultaneous=${state.cloudSync.simultaneousPlaybackEnabled}",
            enabled = false,
            onClick = {},
        )

        val effectiveRelayUrl = com.yawave.app.sync.relay.resolveEffectiveRelayBaseUrl(state.devSyncRelayUrl)
        val relayOverrideTag = if (state.devSyncRelayUrl.isNotBlank()) " (override)" else " (default)"
        SettingItemRow(
            title = "Sync Relay",
            description = "$effectiveRelayUrl$relayOverrideTag, apiKey=${if (state.devSyncRelayApiKey.isNotBlank()) "set" else "none"}",
            enabled = false,
            onClick = {},
        )

        val audioStatusLabel = audioState?.status?.name ?: if (state.player.isPlaying) "Playing" else "Paused"
        SettingItemRow(
            title = "Audio & Beat",
            description = "status=$audioStatusLabel, track=${state.player.currentTrack?.id ?: "—"}, pos=${state.player.positionSec.toInt()}s, pcmTap=${BassMeterBus.hasLivePcmTap}",
            enabled = false,
            onClick = {},
        )

        SettingItemRow(
            title = "Caches",
            description = "lists=${state.cachedListPages.size}, artists=${state.cachedArtistPages.size}, offline=${formatStorageSizeBytes(state.offlineSizeBytes)}",
            enabled = false,
            onClick = {},
        )

        SettingItemRow(
            title = strings.settingsDevToolsResetCooldown,
            description = strings.settingsDevToolsResetCooldownDesc,
            onClick = store::devResetApiProtectionGuard,
        )

        SettingItemRow(
            title = strings.settingsDevToolsReconnectYnison,
            description = strings.settingsDevToolsReconnectYnisonDesc,
            onClick = { store.cloudSyncController.reconnectNow() },
        )

        SettingItemRow(
            title = strings.settingsDevToolsClearCaches,
            description = strings.settingsDevToolsClearCachesDesc,
            onClick = {
                runCatching { SingletonImageLoader.get(platformContext).memoryCache?.clear() }
                store.clearCache()
            },
        )

        SettingItemRow(
            title = strings.settingsDevToolsForceRefresh,
            description = strings.settingsDevToolsForceRefreshDesc,
            onClick = {
                store.refreshAccountStatusIfStale(force = true)
                store.loadWaveSettings()
            },
        )
    }
}

@Composable
internal fun SettingSectionGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(
            text = title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
        )
        content()
    }
}

@Composable
internal fun SettingItemRow(
    title: String,
    description: String = "",
    toggle: Boolean = false,
    checked: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: YaIconId? = null,
    expanded: Boolean? = null,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.42f,
        animationSpec = tween(200),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(contentAlpha)
            .then(
                if (enabled) {
                    Modifier
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (leadingIcon != null) {
            YaIcon(
                icon = leadingIcon,
                size = 20.dp,
                tint = if (enabled && hovered && !toggle) colors.controlsColorPrimaryTextHovered else colors.controlsColorPrimaryTextEnabledVariant,
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = if (enabled && hovered && !toggle) colors.controlsColorPrimaryTextHovered else colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            if (description.isNotEmpty()) {
                Text(
                    text = description,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (toggle) {
            YaSwitch(
                checked = checked,
                onCheckedChange = { if (enabled) onClick() },
            )
        } else if (expanded != null) {
            val chevronRotation by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = tween(200),
            )
            YaIcon(
                icon = YaIconId.ArrowDown,
                size = 24.dp,
                tint = if (enabled && hovered) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
            )
        } else {
            YaIcon(
                icon = YaIconId.ArrowRight,
                size = 24.dp,
                tint = if (enabled && hovered) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingChipRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    description: String = "",
) {
    val colors = YaWaveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (description.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title.isNotEmpty()) {
                    Text(
                        text = title,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = description,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else if (title.isNotEmpty()) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()

                val bg = when {
                    selected -> colors.controlsColorPrimaryDefaultEnabled
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                }
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(bg)
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(idx) },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.controlsColorPrimaryOnDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentColorPicker(
    title: String,
    applyLabel: String,
    selectedHex: String,
    enabled: Boolean = true,
    onSelectHex: (String) -> Unit,
) {
    val colors = YaWaveTheme.colors
    var hexInput by remember(selectedHex) {
        mutableStateOf(
            if (AccentColorPresets.any { it.first.equals(selectedHex, ignoreCase = true) }) "" else selectedHex,
        )
    }
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.42f,
        animationSpec = tween(200),
    )

    Column(
        modifier = Modifier.alpha(contentAlpha),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AccentColorPresets.forEach { (hex, swatchColor) ->
                val selected = selectedHex.equals(hex, ignoreCase = true)
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val ringColor = when {
                    selected -> Color.White
                    enabled && hovered -> Color.White.copy(alpha = 0.55f)
                    else -> Color.Transparent
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(2.dp, ringColor, CircleShape)
                        .then(
                            if (enabled) {
                                Modifier
                                    .hoverable(interaction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        onClick = {
                                            hexInput = ""
                                            onSelectHex(hex)
                                        },
                                    )
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YaTextField(
                value = hexInput,
                onValueChange = { raw -> if (enabled) hexInput = raw.take(7) },
                placeholder = "#7C4DFF",
                leadingIcon = null,
                height = 38.dp,
                modifier = Modifier.width(172.dp),
            )

            val applyInteraction = remember { MutableInteractionSource() }
            val applyHovered by applyInteraction.collectIsHoveredAsState()
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(
                        if (enabled && applyHovered) colors.controlsColorSecondaryDefaultHovered
                        else colors.controlsColorSecondaryDefaultEnabled,
                    )
                    .then(
                        if (enabled) {
                            Modifier
                                .hoverable(applyInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = applyInteraction,
                                    indication = null,
                                    onClick = { onSelectHex(hexInput) },
                                )
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = applyLabel,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppIconPicker(
    description: String,
    selected: AppIconVariant,
    showWinter: Boolean,
    onSelect: (AppIconVariant) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val strings = LocalStrings.current
    val visibleVariants = remember(showWinter) {
        AppIconVariant.entries.filter { it != AppIconVariant.Winter || showWinter }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = description,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            visibleVariants.forEach { variant ->
                val isSelected = variant == selected
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val ringColor = when {
                    isSelected -> colors.controlsColorPrimaryDefaultEnabled
                    hovered -> colors.controlsColorPrimaryTextEnabledVariant.copy(alpha = 0.45f)
                    else -> colors.outlineColorPrimaryDisabled
                }
                Column(
                    modifier = Modifier
                        .width(68.dp)
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(variant) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val iconShape = RoundedCornerShape(14.dp)
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(iconShape)
                            .border(2.5.dp, ringColor, iconShape),
                    ) {
                        AppIconPreviewCanvas(
                            variant = variant,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Text(
                        text = strings.appIconName(variant),
                        color = if (isSelected) {
                            colors.controlsColorPrimaryTextEnabledVariant
                        } else {
                            colors.controlsColorPrimaryTextEnabled
                        },
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val AppIconWavePath: Path by lazy {
    Path().apply {
        fun arc(cx: Float, cy: Float, r: Float, startDeg: Float, sweepDeg: Float) {
            arcTo(
                rect = Rect(cx - r, cy - r, cx + r, cy + r),
                startAngleDegrees = startDeg,
                sweepAngleDegrees = sweepDeg,
                forceMoveTo = false,
            )
        }
        moveTo(96f, 256f)
        lineTo(124f, 256f)
        arc(124f, 272f, 16f, -90f, 90f)
        lineTo(140f, 284f)
        arc(156f, 284f, 16f, 180f, -180f)
        lineTo(172f, 208f)
        arc(188f, 208f, 16f, 180f, 180f)
        lineTo(204f, 352f)
        arc(220f, 352f, 16f, 180f, -180f)
        lineTo(236f, 144f)
        arc(252f, 144f, 16f, 180f, 180f)
        lineTo(268f, 318f)
        arc(284f, 318f, 16f, 180f, -180f)
        lineTo(300f, 198f)
        arc(316f, 198f, 16f, 180f, 180f)
        lineTo(332f, 276f)
        arc(348f, 276f, 16f, 180f, -180f)
        lineTo(364f, 272f)
        arc(380f, 272f, 16f, 180f, 90f)
        lineTo(416f, 256f)
    }
}

@Composable
private fun AppIconPreviewCanvas(
    variant: AppIconVariant,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h) / 512f

        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(variant.bgCenterHex), Color(variant.bgEdgeHex)),
                center = Offset(w / 2f, h / 2f),
                radius = maxOf(w, h) * 0.6f,
            ),
        )

        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            val waveBrush = Brush.verticalGradient(
                0f to Color(variant.waveTopHex),
                0.5f to Color(variant.waveMidHex),
                1f to Color(variant.waveBottomHex),
                startY = 128f,
                endY = 368f,
            )
            drawPath(
                path = AppIconWavePath,
                brush = waveBrush,
                alpha = 0.28f,
                style = Stroke(width = 30f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = AppIconWavePath,
                brush = waveBrush,
                style = Stroke(width = 22f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            if (variant == AppIconVariant.Winter) {
                val flakes = listOf(
                    Triple(Offset(142f, 162f), 18f, Color(0xE0EBF8FF)),
                    Triple(Offset(374f, 348f), 15f, Color(0xD1D2F0FF)),
                    Triple(Offset(368f, 152f), 11f, Color(0xC7F2FBFF)),
                    Triple(Offset(148f, 360f), 8f, Color(0xADC4ECFF)),
                )
                for ((center, radius, color) in flakes) {
                    val strokeW = maxOf(3.2f, radius * 0.28f)
                    for (angleIdx in 0..2) {
                        val rad = angleIdx * (kotlin.math.PI / 3.0)
                        val dx = (kotlin.math.cos(rad) * radius).toFloat()
                        val dy = (kotlin.math.sin(rad) * radius).toFloat()
                        drawLine(
                            color = color,
                            start = Offset(center.x - dx, center.y - dy),
                            end = Offset(center.x + dx, center.y + dy),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

private data class RadioOption<T>(
    val value: T,
    val title: String,
    val description: String,
    val caption: String = "",
)

@Composable
private fun <T> SettingRadioGroup(
    title: String,
    options: List<RadioOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val colors = YaWaveTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (title.isNotEmpty()) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        options.forEach { option ->
            val isSelected = option.value == selected
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = { onSelect(option.value) },
                    ),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .then(
                            if (isSelected) {
                                Modifier.background(colors.controlsColorPrimaryDefaultEnabled)
                            } else {
                                Modifier.border(
                                    width = 1.5.dp,
                                    color = if (hovered) colors.controlsColorPrimaryTextEnabledVariant
                                    else colors.controlsColorPrimaryTextEnabled,
                                    shape = CircleShape,
                                )
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(colors.controlsColorPrimaryOnDefaultEnabled),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = option.title,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (option.description.isNotEmpty()) {
                        Text(
                            text = option.description,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    if (option.caption.isNotEmpty()) {
                        Text(
                            text = option.caption,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

internal fun resolveReserveQuotaIndex(
    quotaBytes: Long,
    presets: List<Long>,
): Int {
    if (presets.isEmpty()) return 0
    if (quotaBytes == OFFLINE_RESERVE_UNLIMITED) {
        return presets.indexOf(OFFLINE_RESERVE_UNLIMITED).takeIf { it >= 0 } ?: presets.lastIndex
    }
    val exact = presets.indexOf(quotaBytes)
    if (exact >= 0) return exact
    var bestIdx = 0
    var bestDist = Long.MAX_VALUE
    presets.forEachIndexed { idx, preset ->
        if (preset == OFFLINE_RESERVE_UNLIMITED) return@forEachIndexed
        val dist = kotlin.math.abs(preset - quotaBytes)
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = idx
        }
    }
    return bestIdx
}

internal fun resolveDownloadSpeedLimitIndex(
    kbps: Int,
    presets: List<Int> = DownloadSpeedLimitPresets,
): Int {
    if (presets.isEmpty()) return 0
    if (kbps <= 0) {
        return presets.indexOf(0).takeIf { it >= 0 } ?: presets.lastIndex
    }
    val exact = presets.indexOf(kbps)
    if (exact >= 0) return exact
    var bestIdx = 0
    var bestDist = Long.MAX_VALUE
    presets.forEachIndexed { idx, preset ->
        if (preset <= 0) return@forEachIndexed
        val dist = kotlin.math.abs(preset.toLong() - kbps.toLong())
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = idx
        }
    }
    return bestIdx
}

internal fun resolveParallelDownloadsIndex(
    limit: Int,
    presets: List<Int> = ParallelDownloadsPresets,
): Int {
    if (presets.isEmpty()) return 0
    val effective = if (limit <= 0) 2 else limit
    val exact = presets.indexOf(effective)
    if (exact >= 0) return exact
    val clamped = effective.coerceIn(presets.first(), presets.last())
    return presets.indexOf(clamped).takeIf { it >= 0 } ?: 0
}

@Composable
internal fun SettingSteppedSlider(
    title: String,
    description: String = "",
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val colors = YaWaveTheme.colors
    val maxIndex = options.lastIndex
    val safeIndex = selectedIndex.coerceIn(0, maxIndex)
    val fraction = if (maxIndex > 0) safeIndex.toFloat() / maxIndex.toFloat() else 0f
    val currentIndex by rememberUpdatedState(safeIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.42f,
        animationSpec = tween(200),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(contentAlpha),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (description.isNotEmpty()) {
                    Text(
                        text = description,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                text = options[safeIndex],
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        SettingsSliderTrack(
            fraction = fraction,
            onFractionChange = { frac ->
                val picked = (frac * maxIndex).roundToInt().coerceIn(0, maxIndex)
                if (picked != currentIndex) {
                    currentOnSelect(picked)
                }
            },
            enabled = enabled && maxIndex > 0,
            pointerInputKey = maxIndex,
        )

        if (options.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = options.first(),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = options.last(),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
internal fun PulseSharpnessSlider(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    minValue: Int = 0,
    maxValue: Int = 100,
) {
    val colors = YaWaveTheme.colors
    val clamped = value.coerceIn(minValue, maxValue)
    val fraction = if (maxValue > minValue) {
        (clamped - minValue).toFloat() / (maxValue - minValue).toFloat()
    } else {
        0f
    }
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "$clamped%",
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        SettingsSliderTrack(
            fraction = fraction,
            onFractionChange = { frac ->
                val picked = (minValue + frac * (maxValue - minValue)).roundToInt().coerceIn(minValue, maxValue)
                if (picked != currentValue) {
                    currentOnChange(picked)
                }
            },
            pointerInputKey = minValue to maxValue,
        )
    }
}

@Composable
internal fun CrossfadeSecondsSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    minValue: Int = 1,
    maxValue: Int = 10,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val clamped = value.coerceIn(minValue, maxValue)
    val fraction = if (maxValue > minValue) {
        (clamped - minValue).toFloat() / (maxValue - minValue).toFloat()
    } else {
        0f
    }
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsSliderTrack(
            fraction = fraction,
            onFractionChange = { frac ->
                val picked = (minValue + frac * (maxValue - minValue)).roundToInt().coerceIn(minValue, maxValue)
                if (picked != currentValue) {
                    currentOnChange(picked)
                }
            },
            modifier = Modifier.weight(1f),
            pointerInputKey = minValue to maxValue,
            fillThumb = false,
        )
        Text(
            text = strings.secondsShort(clamped),
            modifier = Modifier.width(48.dp),
            textAlign = TextAlign.End,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
