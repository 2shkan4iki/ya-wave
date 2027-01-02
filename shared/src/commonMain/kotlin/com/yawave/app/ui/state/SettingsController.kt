package com.yawave.app.ui.state

import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.getPlatform
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.history
import com.yawave.app.network.playlist
import com.yawave.app.network.runSuspendCatching
import com.yawave.app.network.search
import com.yawave.app.notifications.ContentNotificationChecker
import com.yawave.app.notifications.LocalNotificationPayload
import com.yawave.app.notifications.NotificationCategory
import com.yawave.app.notifications.NotificationPermissionState
import com.yawave.app.notifications.PlatformLocalNotifications
import com.yawave.app.notifications.YaMusicNotificationDataSource
import com.yawave.app.notifications.normalizeNotificationCheckIntervalMinutes
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.v2.FullscreenV2StageStyle
import com.yawave.app.ui.theme.ColorExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SettingsController(
    private val store: AppStore,
) {
    private var toastJob: Job? = null
    private var storageScanJob: Job? = null
    private var notificationCheckJob: Job? = null

    private companion object {
        val HEX_COLOR_REGEX = Regex("^#[0-9A-F]{6}$")
    }

    fun setOfflineMode(enabled: Boolean) {
        store.setManualOfflineMode(enabled)
        store.refreshNotificationSchedule()
    }

    fun setAutoDownloadListened(enabled: Boolean) {
        store._state.update { it.copy(autoDownloadListened = enabled) }
        store.persistSettingsNow()
        if (enabled && !store._state.value.hasPlus) {
            showToast(store.strings.autoDownloadsFreeAccountWarning)
        }
    }

    fun setAutoWaveDownloads(enabled: Boolean) {
        store.offlineReserve?.updateSettings { it.copy(autoWaveEnabled = enabled) }
        if (enabled && !store._state.value.hasPlus) {
            showToast(store.strings.autoDownloadsFreeAccountWarning)
        }
    }

    fun setAutoLikedDownloads(enabled: Boolean) {
        store.offlineReserve?.updateSettings { it.copy(autoLikesEnabled = enabled) }
        if (enabled && !store._state.value.hasPlus) {
            showToast(store.strings.autoDownloadsFreeAccountWarning)
        }
    }

    fun setOfflineReserveQuota(bytes: Long) {
        if (bytes <= 0L) return
        store.offlineReserve?.updateSettings { it.copy(quotaBytes = bytes) }
    }

    fun toggleSidebar() {
        store._state.update { it.copy(sidebarCollapsed = !it.sidebarCollapsed) }
        store.persistSettingsNow()
    }

    fun toggleTheme() {
        store._state.update {
            val nextDark = !it.darkTheme
            it.copy(
                darkTheme = nextDark,
                themeMode = if (nextDark) ThemeMode.Dark else ThemeMode.Light,
            )
        }
        store.persistSettingsNow()
    }

    fun setDarkTheme(dark: Boolean) {
        store._state.update {
            it.copy(
                darkTheme = dark,
                themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light,
            )
        }
        store.persistSettingsNow()
    }

    fun setThemeMode(mode: ThemeMode) {
        store._state.update {
            it.copy(
                themeMode = mode,
                darkTheme = when (mode) {
                    ThemeMode.Dark -> true
                    ThemeMode.Light -> false
                    ThemeMode.System -> it.darkTheme
                },
            )
        }
        store.persistSettingsNow()
    }

    fun setCustomAccent(enabled: Boolean) {
        store._state.update { it.copy(customAccent = enabled) }
        store.persistSettingsNow()
    }

    fun setWaveAnimationStyle(style: WaveAnimationStyle) {
        store._state.update { it.copy(waveAnimationStyle = style) }
        store.persistSettingsNow()
    }

    fun setWaveMotion(enabled: Boolean) {
        store._state.update { it.copy(waveMotion = enabled) }
        store.persistSettingsNow()
    }

    fun setSmoothMotion(enabled: Boolean) {
        store._state.update { it.copy(smoothMotion = enabled) }
        store.persistSettingsNow()
    }

    fun setHideNavTrends(hidden: Boolean) {
        store._state.update { it.copy(hideNavTrends = hidden) }
        store.persistSettingsNow()
    }

    fun setHideNavConcerts(hidden: Boolean) {
        store._state.update { it.copy(hideNavConcerts = hidden) }
        store.persistSettingsNow()
    }

    fun setHideNavNonMusic(hidden: Boolean) {
        store._state.update { it.copy(hideNavNonMusic = hidden) }
        store.persistSettingsNow()
    }

    fun setNormalizeVolume(enabled: Boolean) {
        store._state.update { it.copy(normalizeVolume = enabled) }
        store.audioPlayer?.setNormalizeVolume(enabled)
        store.persistSettingsNow()
    }

    internal fun syncBeatCaptureEnabled(state: AppUiState = store._state.value) {
        com.yawave.app.audio.BassMeterBus.captureEnabled =
            (!state.effectiveLightMode && (state.playerBeatPulse || state.waveAuraPulse)) ||
            (state.djMix && state.djSettings.requiresAudioAnalysis())
    }

    private fun updateDjOrCrossfadeSettings(
        debounced: Boolean = false,
        applyToAudioAndDjEngine: Boolean = true,
        transform: (SyncRoomDjSettings) -> SyncRoomDjSettings,
    ) {
        if (store.updateGuestLocalDjSettingsIfOverridden(transform)) {
            if (debounced) {
                store.persistSettingsDebounced()
            } else {
                store.persistSettingsNow()
            }
            return
        }
        store._state.update { st ->
            val next = transform(
                SyncRoomDjSettings(
                    djMix = st.djMix,
                    djSettings = st.djSettings,
                    crossfade = st.crossfade,
                    crossfadeSecs = st.crossfadeSecs,
                ),
            )
            st.copy(
                djMix = next.djMix,
                djSettings = next.djSettings.sanitized(),
                crossfade = next.crossfade,
                crossfadeSecs = next.crossfadeSecs.coerceIn(1, 10),
            )
        }
        if (applyToAudioAndDjEngine) {
            val next = store._state.value
            store.audioPlayer?.setDjSettings(next.djSettings, next.djMix)
            syncBeatCaptureEnabled(next)
            store.onDjSettingsChanged()
        } else {
            store.syncHostDjSettingsToRoom()
            store.syncHostQueueToRoom()
        }
        if (debounced) {
            store.persistSettingsDebounced()
        } else {
            store.persistSettingsNow()
        }
    }

    fun setCrossfade(enabled: Boolean) = updateDjOrCrossfadeSettings { cur ->
        cur.copy(
            crossfade = enabled,
            djMix = if (enabled) false else cur.djMix,
        )
    }

    fun setCrossfadeSecs(secs: Int) = updateDjOrCrossfadeSettings(
        applyToAudioAndDjEngine = false,
    ) { cur ->
        cur.copy(crossfadeSecs = secs.coerceIn(1, 10))
    }

    fun setAddToEnd(enabled: Boolean) {
        store.api.addToEnd = enabled
        store._state.update { it.copy(addToEnd = enabled) }
        store.persistSettingsNow()
    }

    fun setAllowExplicit(enabled: Boolean) {
        store.api.allowExplicit = enabled
        store._state.update { it.copy(allowExplicit = enabled) }
        store.persistSettingsNow()
    }

    fun setLessAi(enabled: Boolean) {
        store.api.lessAi = enabled
        store._state.update { it.copy(lessAi = enabled) }
        store.persistSettingsNow()
    }

    fun setAutostart(enabled: Boolean) {
        store._state.update { it.copy(autostart = enabled) }
        store.persistSettingsNow()
    }

    fun setRunInBackground(enabled: Boolean) {
        store._state.update { it.copy(runInBackground = enabled) }
        store.persistSettingsNow()
    }

    fun setLightMode(enabled: Boolean) {
        store._state.update { it.copy(lightMode = enabled) }
        syncBeatCaptureEnabled()
        store.onAiLightModePolicyChanged()
        store.persistSettingsNow()
    }

    fun setAutoLightModeInGameMode(enabled: Boolean) {
        val effectiveEnabled = if (getPlatform().isDesktop) enabled else false
        store._state.update {
            it.copy(
                autoLightModeInGameMode = effectiveEnabled,
                gameModeActive = if (effectiveEnabled) it.gameModeActive else false,
            )
        }
        syncBeatCaptureEnabled()
        store.onAiLightModePolicyChanged()
        store.persistSettingsNow()
    }

    fun setDisableAiInLightMode(enabled: Boolean) {
        store._state.update { it.copy(disableAiInLightMode = enabled) }
        store.onAiLightModePolicyChanged()
        store.persistSettingsNow()
    }

    fun setGameModeActive(active: Boolean) {
        if (!getPlatform().isDesktop) return
        if (store._state.value.gameModeActive == active) return
        store._state.update { it.copy(gameModeActive = active) }
        syncBeatCaptureEnabled()
        store.onAiLightModePolicyChanged()
    }

    fun setDjMix(enabled: Boolean) = updateDjOrCrossfadeSettings { cur ->
        cur.copy(
            djMix = enabled,
            crossfade = if (enabled) false else cur.crossfade,
        )
    }

    fun setDjEngineVersion(version: DjEngineVersion) = updateDjOrCrossfadeSettings { cur ->
        cur.copy(djSettings = cur.djSettings.copy(engineVersion = version).sanitized())
    }

    fun setDjV2Mode(mode: DjV2Mode) = updateDjOrCrossfadeSettings { cur ->
        cur.copy(djSettings = cur.djSettings.copy(v2Mode = mode).sanitized())
    }

    fun applyDjPreset(preset: DjPreset) = updateDjOrCrossfadeSettings { cur ->
        val dj = cur.djSettings
        val nextDj = if (preset == DjPreset.Custom) {
            dj.copy(preset = DjPreset.Custom, v2Mode = DjV2Mode.Manual).sanitized()
        } else {
            DjMixSettings.forPreset(
                preset,
                version = dj.engineVersion,
                v2Mode = DjV2Mode.Manual,
            ).copy(
                autoScope = dj.autoScope,
                autoIntensity = dj.autoIntensity,
                autoAllowMidTrackOut = dj.autoAllowMidTrackOut,
                autoAllowMidTrackIn = dj.autoAllowMidTrackIn,
                autoMixOutMinPct = dj.autoMixOutMinPct,
                autoMixOutMaxPct = dj.autoMixOutMaxPct,
                autoMixInMinPct = dj.autoMixInMinPct,
                autoMixInMaxPct = dj.autoMixInMaxPct,
                autoAllowTempoSync = dj.autoAllowTempoSync,
                autoAllowColorFx = dj.autoAllowColorFx,
                autoAllowVinylBrake = dj.autoAllowVinylBrake,
                mixOnManualSkip = dj.mixOnManualSkip,
                manualSkipDurationSec = dj.manualSkipDurationSec,
            ).sanitized()
        }
        cur.copy(djSettings = nextDj)
    }

    fun updateDjSettings(debounced: Boolean = false, transform: (DjMixSettings) -> DjMixSettings) =
        updateDjOrCrossfadeSettings(debounced = debounced) { state ->
            val cur = state.djSettings.sanitized()
            val transformed = transform(cur).sanitized()
            val manualFieldsChanged =
                transformed.copy(
                    engineVersion = cur.engineVersion,
                    preset = cur.preset,
                    v2Mode = cur.v2Mode,
                    autoScope = cur.autoScope,
                    autoIntensity = cur.autoIntensity,
                    autoAllowMidTrackOut = cur.autoAllowMidTrackOut,
                    autoAllowMidTrackIn = cur.autoAllowMidTrackIn,
                    autoMixOutMinPct = cur.autoMixOutMinPct,
                    autoMixOutMaxPct = cur.autoMixOutMaxPct,
                    autoMixInMinPct = cur.autoMixInMinPct,
                    autoMixInMaxPct = cur.autoMixInMaxPct,
                    autoAllowTempoSync = cur.autoAllowTempoSync,
                    autoAllowColorFx = cur.autoAllowColorFx,
                    autoAllowVinylBrake = cur.autoAllowVinylBrake,
                ) != cur
            val finalDj = if (transformed.v2Mode == DjV2Mode.Manual &&
                transformed.preset == cur.preset &&
                transformed.preset != DjPreset.Custom &&
                manualFieldsChanged
            ) {
                transformed.copy(preset = DjPreset.Custom)
            } else {
                transformed
            }
            state.copy(djSettings = finalDj)
        }

    fun resetDjSettings() = updateDjOrCrossfadeSettings { state ->
        val cur = state.djSettings
        val nextDj = if (cur.v2Mode == DjV2Mode.Auto) {
            DjMixSettings(
                engineVersion = cur.engineVersion,
                v2Mode = DjV2Mode.Auto,
            ).sanitized()
        } else {
            DjMixSettings.forPreset(
                DjPreset.Club,
                version = cur.engineVersion,
                v2Mode = DjV2Mode.Manual,
            ).sanitized()
        }
        state.copy(djSettings = nextDj)
    }

    fun setTrackColorAccent(enabled: Boolean) {
        store._state.update {
            it.copy(
                trackColorAccent = enabled,
                customAccent = enabled || !it.accentColorHex.equals(ColorExtractor.DEFAULT_ACCENT_HEX, ignoreCase = true),
            )
        }
        store.persistSettingsNow()
    }

    fun setAccentColorHex(hex: String) {
        val cleaned = hex.trim().uppercase()
        val normalized = if (cleaned.startsWith("#")) cleaned else "#$cleaned"
        if (!HEX_COLOR_REGEX.matches(normalized)) return
        val isDefault = normalized.equals(ColorExtractor.DEFAULT_ACCENT_HEX, ignoreCase = true)
        store._state.update {
            it.copy(
                trackColorAccent = false,
                accentColorHex = normalized,
                customAccent = !isDefault,
            )
        }
        store.persistSettingsNow()
    }

    fun setAppIcon(variant: AppIconVariant) {
        store._state.update {
            it.copy(
                appIcon = variant,
                appIconUserSelected = true,
            )
        }
        store.persistSettingsNow()
        com.yawave.app.PlatformAppIcon.apply(store._state.value.effectiveAppIcon)
    }

    fun setNewYearThemeEnabled(enabled: Boolean) {
        store._state.update { cur ->
            val resetWinterIcon = !enabled && cur.appIcon == AppIconVariant.Winter
            cur.copy(
                newYearThemeEnabled = enabled,
                devForceNewYearTheme = if (!enabled && cur.devForceNewYearTheme == true) null else cur.devForceNewYearTheme,
                appIcon = if (resetWinterIcon) AppIconVariant.Default else cur.appIcon,
                appIconUserSelected = if (resetWinterIcon) false else cur.appIconUserSelected,
            )
        }
        store.persistSettingsNow()
        com.yawave.app.PlatformAppIcon.apply(store._state.value.effectiveAppIcon)
    }

    fun refreshSeasonalTheme(isNewYearSeason: Boolean = com.yawave.app.ui.theme.isNewYearSeasonNow()) {
        var resetWinterIcon = false
        store._state.update { cur ->
            val withSeason = if (cur.isNewYearSeason == isNewYearSeason) {
                cur
            } else {
                cur.copy(isNewYearSeason = isNewYearSeason)
            }
            val shouldReset = !withSeason.isNewYearThemeActive && withSeason.appIcon == AppIconVariant.Winter
            resetWinterIcon = shouldReset
            if (shouldReset) {
                withSeason.copy(
                    appIcon = AppIconVariant.Default,
                    appIconUserSelected = false,
                )
            } else {
                withSeason
            }
        }
        if (resetWinterIcon) {
            store.persistSettingsNow()
        }
        com.yawave.app.PlatformAppIcon.apply(store._state.value.effectiveAppIcon)
    }

    fun setPlayerBlurredBg(enabled: Boolean) {
        val effectiveEnabled = if (getPlatform().isMobile) true else enabled
        store._state.update { it.copy(playerBlurredBg = effectiveEnabled) }
        store.persistSettingsNow()
    }

    fun setPlayerBeatPulse(enabled: Boolean) {
        store._state.update {
            it.copy(
                playerBeatPulse = enabled,
                playerCoverShake = if (getPlatform().isMobile || !enabled) false else it.playerCoverShake,
            )
        }
        syncBeatCaptureEnabled()
        store.persistSettingsNow()
    }

    fun setPlayerCoverShake(enabled: Boolean) {
        val effectiveEnabled = if (getPlatform().isMobile) false else enabled
        store._state.update {
            if (!it.playerBeatPulse && effectiveEnabled) it else it.copy(playerCoverShake = effectiveEnabled)
        }
        store.persistSettingsNow()
    }

    fun setPlayerPulseSharpness(value: Int) {
        val clamped = value.coerceIn(0, 100)
        if (store._state.value.playerPulseSharpness == clamped) return
        com.yawave.app.audio.BassMeterBus.setSharpnessPercent(clamped)
        store._state.update { it.copy(playerPulseSharpness = clamped) }
        store.persistSettingsDebounced()
    }

    fun setMixTransitionAnimation(enabled: Boolean) {
        store._state.update {
            it.copy(
                mixTransitionAnimation = enabled,
                activeMixVisual = if (enabled) it.activeMixVisual else null,
            )
        }
        if (!enabled) {
            store.clearMixVisual()
        }
        store.persistSettingsNow()
    }

    fun setCoverTransitionStyle(style: CoverTransitionStyle) {
        val effectiveStyle = if (style == CoverTransitionStyle.Spin && !store._state.value.devFullscreenCoverSpin) {
            CoverTransitionStyle.DepthDissolve
        } else {
            style
        }
        if (store._state.value.coverTransitionStyle == effectiveStyle) return
        store._state.update { it.copy(coverTransitionStyle = effectiveStyle) }
        store.persistSettingsNow()
    }

    fun setWaveLiveAura(enabled: Boolean) {
        // Wave aura was removed from the Wave screen; always keep disabled.
        store._state.update { it.copy(waveLiveAura = false) }
        store.persistSettingsNow()
    }

    fun setWaveAuraPulse(enabled: Boolean) {
        store._state.update { it.copy(waveAuraPulse = enabled) }
        syncBeatCaptureEnabled()
        store.persistSettingsNow()
    }

    fun setWaveVideoClips(enabled: Boolean) {
        store._state.update {
            it.copy(
                waveVideoClips = enabled,
                waveLiveAura = if (enabled) false else it.waveLiveAura,
            )
        }
        store.persistSettingsNow()
    }

    fun setPlayerVideoClips(enabled: Boolean) {
        if (store._state.value.playerVideoClips == enabled) return
        store._state.update { it.copy(playerVideoClips = enabled) }
        store.persistSettingsNow()
    }

    fun setWaveTrackCover(enabled: Boolean) {
        store._state.update {
            it.copy(
                waveTrackCover = enabled,
                waveLiveAura = if (enabled) false else it.waveLiveAura,
            )
        }
        store.persistSettingsNow()
    }

    fun setWaveFps(fps: Int) {
        val normalized = normalizeWaveFps(fps)
        if (store._state.value.waveFps == normalized) return
        store._state.update { it.copy(waveFps = normalized) }
        store.persistSettingsNow()
    }

    fun setSloplessEnabled(enabled: Boolean) {
        store._state.update {
            it.copy(
                sloplessEnabled = enabled,
                sloplessBlockEnabled = if (!enabled) false else it.sloplessBlockEnabled,
                sloplessHideFromLists = if (!enabled) false else it.sloplessHideFromLists,
                sloplessAiTrackIds = if (enabled) it.sloplessAiTrackIds else emptySet(),
                sloplessAiArtistIds = if (enabled) it.sloplessAiArtistIds else emptySet(),
            )
        }
        store.persistSettingsNow()
        store.refreshSloplessForSettingsChange()
        if (enabled) {
            store.checkCurrentTrackSlopless()
        }
    }

    fun setSloplessBlockEnabled(enabled: Boolean) {
        store._state.update {
            if (!it.sloplessEnabled && enabled) it else it.copy(sloplessBlockEnabled = enabled)
        }
        store.persistSettingsNow()
        if (enabled && store._state.value.sloplessEnabled) {
            store.checkCurrentTrackSlopless()
        }
    }

    fun setSloplessHideFromLists(enabled: Boolean) {
        store._state.update {
            if (!it.sloplessEnabled && enabled) it else it.copy(sloplessHideFromLists = enabled)
        }
        store.persistSettingsNow()
        if (enabled && store._state.value.sloplessEnabled) {
            store.refreshSloplessForSettingsChange()
        }
    }

    fun setSloplessMode(mode: SloplessMode) {
        store._state.update { it.copy(sloplessMode = mode) }
        store.persistSettingsNow()
        if (store._state.value.sloplessEnabled) {
            store.refreshSloplessForSettingsChange()
            store.checkCurrentTrackSlopless()
        }
    }

    fun setSloplessArtistThreshold(percent: Int) {
        val valid = if (percent in setOf(5, 10, 25, 50)) percent else 10
        store._state.update { it.copy(sloplessArtistThreshold = valid) }
        store.persistSettingsNow()
        if (store._state.value.sloplessEnabled) {
            store.refreshSloplessForSettingsChange()
            store.checkCurrentTrackSlopless()
        }
    }

    fun setUncensoredTracks(enabled: Boolean) {
        com.yawave.app.network.FckCensorService.enabled = enabled
        store._state.update { it.copy(uncensoredTracks = enabled) }
        store.clearPreloadedNext()
        store.persistSettingsNow()
        if (enabled) {
            store.preloadFckCensorCatalog()
        }
        if (store._state.value.player.isPlaying) {
            store.scheduleNextTrackPreload()
        }
    }

    fun applyBypass451ToApi() {
        val st = store._state.value
        if (!st.bypass451) {
            store.api.setApiProxy(null)
            return
        }
        when (st.bypass451Mode) {
            Bypass451Mode.BuiltIn -> store.api.setBypass451(true)
            Bypass451Mode.Custom -> {
                val valid = YaMusicApi.normalizeApiProxy(st.bypass451CustomUrl)
                store.api.setApiProxy(valid ?: YaMusicApi.BYPASS_451_PROXY_URL)
            }
        }
    }

    fun setBypass451(enabled: Boolean) {
        store._state.update {
            it.copy(
                bypass451 = enabled,
                bypass451PromptShown = if (enabled) true else it.bypass451PromptShown,
            )
        }
        applyBypass451ToApi()
        store.persistSettingsNow()
    }

    fun markBypass451PromptShown() {
        if (store._state.value.bypass451PromptShown) return
        store._state.update { it.copy(bypass451PromptShown = true) }
        store.persistSettingsNow()
    }

    fun applyStartupBypass451(enabled: Boolean, mode: Bypass451Mode, customUrl: String) {
        if (!enabled) {
            store._state.update {
                it.copy(
                    bypass451 = false,
                    bypass451PromptShown = true,
                )
            }
            applyBypass451ToApi()
            store.persistSettingsNow()
            return
        }
        when (mode) {
            Bypass451Mode.BuiltIn -> {
                store._state.update {
                    it.copy(
                        bypass451 = true,
                        bypass451Mode = Bypass451Mode.BuiltIn,
                        bypass451PromptShown = true,
                    )
                }
            }
            Bypass451Mode.Custom -> {
                val normalized = YaMusicApi.normalizeApiProxy(customUrl.trim())
                if (normalized == null || !normalized.startsWith("https://", ignoreCase = true)) {
                    showToast(store.strings.settingsNetworkProxyInvalid)
                    return
                }
                store._state.update {
                    it.copy(
                        bypass451 = true,
                        bypass451Mode = Bypass451Mode.Custom,
                        bypass451CustomUrl = normalized,
                        bypass451PromptShown = true,
                    )
                }
            }
        }
        applyBypass451ToApi()
        store.persistSettingsNow()
    }

    fun setBypass451Mode(mode: Bypass451Mode) {
        store._state.update { it.copy(bypass451Mode = mode) }
        applyBypass451ToApi()
        store.persistSettingsNow()
    }

    fun setBypass451CustomUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        val normalized = YaMusicApi.normalizeApiProxy(trimmed)
        if (normalized == null || !normalized.startsWith("https://", ignoreCase = true)) {
            showToast(store.strings.settingsNetworkProxyInvalid)
            return
        }
        store._state.update {
            it.copy(
                bypass451CustomUrl = normalized,
                bypass451Mode = Bypass451Mode.Custom,
            )
        }
        applyBypass451ToApi()
        store.persistSettingsNow()
        showToast(store.strings.settingsNetworkProxySaved)
    }

    fun openErrorLogs() {
        if (!com.yawave.app.network.ErrorLogStorage.hasErrors()) {
            showToast(store.strings.errorLogEmpty)
            return
        }
        com.yawave.app.network.ErrorLogStorage.openErrorLog()
            .onFailure { err ->
                showToast(err.message ?: store.strings.errorLogEmpty)
            }
    }

    fun refreshStorageBreakdown() {
        storageScanJob?.cancel()
        store._state.update { it.copy(storageBreakdown = it.storageBreakdown.copy(loading = true)) }
        val uid = store._state.value.uid
        storageScanJob = store.scope.launch {
            val scanned = runSuspendCatching { scanAppStorageBreakdown(uid) }
                .getOrElse { store._state.value.storageBreakdown.copy(loading = false) }
            val current = store._state.value
            val normalized = scanned.copy(
                audioBytes = maxOf(scanned.audioBytes, current.offlineSizeBytes),
                audioFileCount = maxOf(scanned.audioFileCount, current.downloadedTracks.size),
                scanned = true,
                loading = false,
            )
            store._state.update { it.copy(storageBreakdown = normalized) }
        }
    }

    fun clearStorageCategory(category: AppStorageCategory) {
        when (category) {
            AppStorageCategory.Audio -> {
                val hadDownloads = store._state.value.downloadedTracks.isNotEmpty() ||
                    store._state.value.offlineSizeBytes > 0L
                if (hadDownloads) {
                    store.clearOfflineDownloads()
                }
                store.scope.launch {
                    runSuspendCatching { clearPlatformAudioTempCaches() }
                    refreshStorageBreakdown()
                }
                if (!hadDownloads) {
                    showToast(store.strings.storageCategoryCleared)
                }
            }
            AppStorageCategory.Photos -> {
                store.scope.launch {
                    runSuspendCatching { clearPlatformPhotoCaches() }
                    refreshStorageBreakdown()
                }
                showToast(store.strings.storageCategoryCleared)
            }
            AppStorageCategory.Text -> {
                runCatching { com.yawave.app.network.SloplessService.clearCache() }
                store._state.update {
                    it.copy(
                        landings = emptyMap(),
                        search = SearchUiState(),
                        artistPage = ArtistPageUiState(),
                        myArtists = MyArtistsUiState(),
                        history = HistoryUiState(),
                        chart = ChartUiState(),
                        cachedListPages = emptyMap(),
                        cachedArtistPages = emptyMap(),
                        cachedCollectionSections = emptyMap(),
                        cachedArtistFamiliar = emptyMap(),
                    )
                }
                store.scope.launch {
                    runSuspendCatching { clearPlatformTextAndLogCaches() }
                    runSuspendCatching { com.yawave.app.lyrics.LyricsModelManager.clearSyncedLyricsCache() }
                    refreshStorageBreakdown()
                }
                showToast(store.strings.storageCategoryCleared)
            }
            AppStorageCategory.AiModels -> {
                store.deleteAllAiModels()
                showToast(store.strings.storageCategoryCleared)
            }
            AppStorageCategory.Other -> {
                store.scope.launch {
                    runSuspendCatching { clearPlatformOtherCaches() }
                    refreshStorageBreakdown()
                }
                showToast(store.strings.storageCategoryCleared)
            }
        }
    }

    fun clearCache() {
        runCatching { com.yawave.app.network.SloplessService.clearCache() }
        store._state.update {
            it.copy(
                landings = emptyMap(),
                search = SearchUiState(),
                artistPage = ArtistPageUiState(),
                myArtists = MyArtistsUiState(),
                history = HistoryUiState(),
                chart = ChartUiState(),
                cachedListPages = emptyMap(),
                cachedArtistPages = emptyMap(),
                cachedCollectionSections = emptyMap(),
                cachedArtistFamiliar = emptyMap(),
            )
        }
        showToast(store.strings.cacheCleared)
        store.scope.launch {
            runSuspendCatching { clearPlatformPhotoCaches() }
            runSuspendCatching { clearPlatformAudioTempCaches() }
            runSuspendCatching { clearPlatformTextAndLogCaches() }
            runSuspendCatching { com.yawave.app.lyrics.LyricsModelManager.clearSyncedLyricsCache() }
            runSuspendCatching { clearPlatformOtherCaches() }
            if (store._state.value.storageBreakdown.scanned) {
                refreshStorageBreakdown()
            }
        }
    }

    fun setLang(lang: String) {
        store.api.setLang(lang)
        store._state.update { it.copy(lang = lang) }
        store.persistSettingsNow()
    }

    fun requestLangChange(targetLang: String) {
        val normalized = targetLang.trim().ifEmpty { "ru" }
        if (store._state.value.lang.equals(normalized, ignoreCase = true)) return
        openModal(ActiveModal.ConfirmLanguageChange(normalized))
    }

    fun confirmLangChange(targetLang: String) {
        val normalized = targetLang.trim().ifEmpty { "ru" }
        store.api.setLang(normalized)
        store._state.update {
            it.copy(
                lang = normalized,
                activeModal = null,
                capturingHotkey = null,
                landings = emptyMap(),
                search = SearchUiState(),
                artistPage = ArtistPageUiState(),
                myArtists = MyArtistsUiState(),
                history = HistoryUiState(),
                chart = ChartUiState(),
                wave = WaveUiState(),
            )
        }
        store.persistSettingsNow()
        store.onReloadApp()
    }

    fun setEqEnabled(enabled: Boolean) {
        val next = store._state.value.eq.copy(enabled = enabled).normalized()
        store._state.update { it.copy(eq = next) }
        store.audioPlayer?.setEqualizer(next)
        store.persistSettingsNow()
    }

    fun selectEqPreset(presetIndex: Int) {
        val idx = presetIndex.coerceIn(0, AudioEq.PRESETS.lastIndex)
        val preset = AudioEq.PRESETS[idx]
        val cur = store._state.value.eq
        val next = cur.copy(
            presetIndex = idx,
            gains = if (idx == 0) cur.gains else preset.gains,
            preamp = if (idx == 0) cur.preamp else 1.0f,
        ).normalized()
        store._state.update { it.copy(eq = next) }
        store.audioPlayer?.setEqualizer(next)
        store.persistSettingsNow()
    }

    fun setEqPreamp(preamp: Float) {
        val rounded = (kotlin.math.round(preamp * 20f) / 20f).coerceIn(AudioEq.MIN_PREAMP, AudioEq.MAX_PREAMP)
        if (store._state.value.eq.preamp == rounded) return
        val next = store._state.value.eq.copy(preamp = rounded).normalized()
        store._state.update { it.copy(eq = next) }
        store.audioPlayer?.setEqualizer(next)
        store.persistSettingsDebounced()
    }

    fun setEqBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until 10) return
        val rounded = (kotlin.math.round(gainDb * 2f) / 2f).coerceIn(AudioEq.MIN_GAIN_DB, AudioEq.MAX_GAIN_DB)
        val cur = store._state.value.eq
        if (cur.gains.getOrNull(bandIndex) == rounded) return
        val updatedGains = cur.gains.toMutableList().apply {
            while (size < 10) add(0f)
            this[bandIndex] = rounded
        }
        val next = cur.copy(presetIndex = 0, gains = updatedGains).normalized()
        store._state.update { it.copy(eq = next) }
        store.audioPlayer?.setEqualizer(next)
        store.persistSettingsDebounced()
    }

    fun resetEq() {
        val next = AudioEqSettings(enabled = store._state.value.eq.enabled)
        store._state.update { it.copy(eq = next) }
        store.audioPlayer?.setEqualizer(next)
        store.persistSettingsNow()
    }

    fun setQuality(quality: Int) {
        val requested = quality.coerceIn(0, 2)
        val blockedLossless = requested == 0 && !store._state.value.hasPlus
        val q = if (blockedLossless) 1 else requested
        val changed = store.api.quality != q
        store.api.quality = q
        store._state.update { it.copy(audioQuality = q) }
        store.persistSettingsNow()
        showToast(if (blockedLossless) store.strings.qualityLosslessRequiresPlus else store.strings.qualityToast(q))
        if (changed) {
            store.clearPreloadedNext()
            store.onAudioQualityChangedForDownloads()
        }
        if (changed && store.audioPlayer != null) {
            val p = store._state.value.player
            val current = p.currentTrack
            if (current != null) {
                store.startTrackPlayback(current, startPositionSec = store.playbackPositionSec.value)
            }
        }
    }

    fun openModal(modal: ActiveModal) {
        if (modal is ActiveModal.EditPlaylist && modal.playlist.kind == "3") return
        if (modal is ActiveModal.WaveTune && store.guardGuestPlaybackControl()) return
        store._state.update { it.copy(activeModal = modal, capturingHotkey = null) }
        if (modal is ActiveModal.TrackAbout) {
            store.loadTrackAbout(modal.track)
        } else if (modal is ActiveModal.WaveTune && store._state.value.wave.settingGroups.isEmpty()) {
            store.loadWaveSettings()
        }
    }

    fun closeModal() {
        store._state.update { it.copy(activeModal = null, capturingHotkey = null) }
    }

    fun startHotkeyCapture(action: HotkeyAction, slot: Int = 0) {
        store._state.update { st ->
            val target = action to slot
            st.copy(capturingHotkey = if (st.capturingHotkey == target) null else target)
        }
    }

    fun cancelHotkeyCapture() {
        store._state.update { it.copy(capturingHotkey = null) }
    }

    fun assignHotkey(action: HotkeyAction, slot: Int, keyName: String) {
        if (!HotkeyKeyCatalog.isSupportedName(keyName)) return
        store._state.update { st ->
            st.copy(
                hotkeys = assignHotkeyBinding(st.hotkeys, action, slot, keyName),
                capturingHotkey = null,
            )
        }
        store.persistSettingsNow()
    }

    fun resetHotkeys() {
        store._state.update {
            it.copy(
                hotkeys = defaultHotkeyBindings(),
                capturingHotkey = null,
            )
        }
        store.persistSettingsNow()
    }

    fun showToast(message: String) {
        toastJob?.cancel()
        store._state.update { it.copy(toast = message) }
        toastJob = store.scope.launch {
            delay(2800L)
            store._state.update { if (it.toast == message) it.copy(toast = null) else it }
        }
    }

    fun setOfflineRoomEnabled(enabled: Boolean) {
        store._state.update { it.copy(offlineRoomEnabled = enabled) }
        store.syncRoomController.setFeatureEnabled(enabled)
        store.persistSettingsNow()
    }

    fun setOfflineRoomTransportMode(mode: OfflineRoomTransportMode) {
        val effective = effectiveOfflineRoomTransport(mode, getPlatform().isMobile)
        store._state.update { it.copy(offlineRoomTransportMode = effective) }
        store.syncRoomController.clearError()
        store.persistSettingsNow()
    }

    fun setOfflineRoomGuestPermissions(permissions: GuestPlaybackPermissions) {
        store._state.update { it.copy(offlineRoomGuestPermissions = permissions) }
        store.syncRoomController.setHostGuestPermissions(permissions)
        store.persistSettingsNow()
    }

    fun setOfflineRoomPausePlayPermission(mode: GuestPermissionMode) {
        setOfflineRoomGuestPermissions(
            store._state.value.offlineRoomGuestPermissions.copy(pausePlay = mode),
        )
    }

    fun setOfflineRoomSeekPermission(mode: GuestPermissionMode) {
        setOfflineRoomGuestPermissions(
            store._state.value.offlineRoomGuestPermissions.copy(seek = mode),
        )
    }

    fun setOfflineRoomSkipPermission(mode: GuestPermissionMode) {
        setOfflineRoomGuestPermissions(
            store._state.value.offlineRoomGuestPermissions.copy(skip = mode),
        )
    }

    fun setOfflineRoomQueuePermission(mode: GuestPermissionMode) {
        setOfflineRoomGuestPermissions(
            store._state.value.offlineRoomGuestPermissions.copy(queue = mode),
        )
    }

    fun setOfflineRoomBluetoothOffsetMs(offsetMs: Long) {
        val clamped = offsetMs.coerceIn(-300L, 300L)
        store._state.update { it.copy(offlineRoomBluetoothOffsetMs = clamped) }
        store.syncRoomController.setBluetoothLatencyOffsetMs(clamped)
        store.persistSettingsDebounced()
    }

    fun setCloudSyncEnabled(enabled: Boolean) {
        store._state.update { it.copy(cloudSyncEnabled = enabled) }
        store.persistSettingsNow()
        store.cloudSyncController.onSettingsChanged()
    }

    fun setCloudSyncPrivateGroup(enabled: Boolean) {
        store._state.update { it.copy(cloudSyncPrivateGroup = enabled) }
        store.persistSettingsNow()
        store.cloudSyncController.onSettingsChanged()
    }

    fun setCloudSyncDeviceName(name: String) {
        val sanitized = name.trim().take(64)
        store._state.update { it.copy(cloudSyncDeviceName = sanitized) }
        store.persistSettingsNow()
        store.cloudSyncController.onSettingsChanged()
    }

    fun setCloudSyncReportPlays(enabled: Boolean) {
        store._state.update { it.copy(cloudSyncReportPlays = enabled) }
        store.persistSettingsNow()
        store.cloudSyncController.onSettingsChanged()
    }

    fun refreshNotificationPermission() {
        store.scope.launch {
            val state = runSuspendCatching { PlatformLocalNotifications.permissionState() }
                .getOrDefault(NotificationPermissionState.NotDetermined)
            store._state.update { it.copy(notificationPermissionState = state) }
            if (store._state.value.notificationsEnabled) {
                store.refreshNotificationSchedule()
            }
        }
    }

    fun openNotificationSystemSettings() {
        PlatformLocalNotifications.openSystemSettings()
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        if (!enabled) {
            notificationCheckJob?.cancel()
            store._state.update {
                it.copy(
                    notificationsEnabled = false,
                    notificationsChecking = false,
                    notificationsLastCheckResult = null,
                )
            }
            store.persistSettingsNow()
            store.refreshNotificationSchedule()
            return
        }
        store._state.update { it.copy(notificationsEnabled = true) }
        store.persistSettingsNow()
        store.scope.launch {
            val current = runSuspendCatching { PlatformLocalNotifications.permissionState() }
                .getOrDefault(NotificationPermissionState.NotDetermined)
            val resolved = if (current == NotificationPermissionState.Granted) {
                current
            } else {
                runSuspendCatching { PlatformLocalNotifications.requestPermission() }
                    .getOrDefault(NotificationPermissionState.Denied)
            }
            store._state.update { it.copy(notificationPermissionState = resolved) }
            store.refreshNotificationSchedule()
            if (resolved == NotificationPermissionState.Granted) {
                checkNotificationsNow(silent = true)
            }
        }
    }

    fun setNotifyNewReleases(enabled: Boolean) {
        store._state.update { it.copy(notifyNewReleases = enabled) }
        store.persistSettingsNow()
        store.refreshNotificationSchedule()
    }

    fun setNotifyReleasesFavoriteArtistsOnly(enabled: Boolean) {
        store._state.update { it.copy(notifyReleasesFavoriteArtistsOnly = enabled) }
        store.persistSettingsNow()
    }

    fun setNotifyConcerts(enabled: Boolean) {
        store._state.update { it.copy(notifyConcerts = enabled) }
        store.persistSettingsNow()
        store.refreshNotificationSchedule()
    }

    fun setNotifyPodcasts(enabled: Boolean) {
        store._state.update { it.copy(notifyPodcasts = enabled) }
        store.persistSettingsNow()
        store.refreshNotificationSchedule()
    }

    fun setNotifyRecommendations(enabled: Boolean) {
        store._state.update { it.copy(notifyRecommendations = enabled) }
        store.persistSettingsNow()
        store.refreshNotificationSchedule()
    }

    fun setNotifyTrackSwitch(enabled: Boolean) {
        store._state.update { it.copy(notifyTrackSwitch = enabled) }
        store.persistSettingsNow()
    }

    fun setNotificationsCheckIntervalMinutes(minutes: Int) {
        val normalized = normalizeNotificationCheckIntervalMinutes(minutes)
        store._state.update { it.copy(notificationsCheckIntervalMinutes = normalized) }
        store.persistSettingsNow()
        store.refreshNotificationSchedule()
    }

    fun checkNotificationsNow(silent: Boolean = false) {
        if (notificationCheckJob?.isActive == true) return
        val st = store._state.value
        val strings = store.strings
        if (st.offlineMode || !st.networkAvailable) {
            if (!silent) {
                store._state.update {
                    it.copy(notificationsLastCheckResult = strings.settingsNotificationsCheckOffline)
                }
            }
            return
        }
        notificationCheckJob = store.scope.launch {
            if (!silent) {
                store._state.update {
                    it.copy(
                        notificationsChecking = true,
                        notificationsLastCheckResult = null,
                    )
                }
            }
            try {
                val latest = store._state.value
                val checker = ContentNotificationChecker(
                    dataSource = YaMusicNotificationDataSource(store.api),
                    seenStore = store.notificationSeenStore,
                )
                val result = checker.check(
                    uid = latest.uid,
                    settings = store.currentPersistedSettings(),
                    isOffline = latest.offlineMode || !latest.networkAvailable,
                )
                if (!silent) {
                    val statusText = when {
                        result.skippedReason == "offline" -> strings.settingsNotificationsCheckOffline
                        result.seededBaseline -> strings.settingsNotificationsCheckSeeded
                        result.newItemCount > 0 -> strings.settingsNotificationsCheckFound(result.newItemCount)
                        else -> strings.settingsNotificationsCheckNoEvents
                    }
                    store._state.update {
                        it.copy(
                            notificationsChecking = false,
                            notificationsLastCheckResult = statusText,
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!silent) {
                    store._state.update {
                        it.copy(
                            notificationsChecking = false,
                            notificationsLastCheckResult = strings.settingsNotificationsCheckNoEvents,
                        )
                    }
                }
            }
        }
    }

    fun sendTestNotification() {
        store.scope.launch {
            val strings = store.strings
            val current = runCatching { PlatformLocalNotifications.permissionState() }
                .getOrDefault(NotificationPermissionState.NotDetermined)
            val resolved = if (current == NotificationPermissionState.Granted) {
                current
            } else {
                runCatching { PlatformLocalNotifications.requestPermission() }
                    .getOrDefault(NotificationPermissionState.Denied)
            }
            store._state.update { it.copy(notificationPermissionState = resolved) }
            val sent = if (resolved == NotificationPermissionState.Granted) {
                PlatformLocalNotifications.show(
                    LocalNotificationPayload(
                        id = "yawave-test-${com.yawave.app.auth.currentEpochMillis()}",
                        category = NotificationCategory.NewReleases,
                        title = strings.settingsNotificationsTestTitle,
                        body = strings.settingsNotificationsTestBody,
                        deepLinkUrl = "yandexmusic://new-releases",
                    ),
                )
            } else {
                false
            }
            val msg = if (sent) strings.settingsNotificationsTestSent else strings.settingsNotificationsTestFailed
            store._state.update { it.copy(notificationsLastCheckResult = msg) }
            store.showToast(msg)
        }
    }

    fun resetNotificationSeenState() {
        store.scope.launch {
            val uid = store._state.value.uid
            runCatching { store.notificationSeenStore.clear(uid) }
            val msg = store.strings.settingsDevToolsResetSeenDone
            store._state.update {
                it.copy(
                    notificationsLastCheckResult = msg,
                    devLastActionMessage = msg,
                )
            }
            store.showToast(msg)
        }
    }

    fun setDevForceNewYearTheme(value: Boolean?) {
        store._state.update { cur ->
            val updated = cur.copy(devForceNewYearTheme = value)
            if (!updated.isNewYearThemeActive && updated.appIcon == AppIconVariant.Winter) {
                updated.copy(
                    appIcon = AppIconVariant.Default,
                    appIconUserSelected = false,
                )
            } else {
                updated
            }
        }
        store.persistSettingsNow()
        com.yawave.app.PlatformAppIcon.apply(store._state.value.effectiveAppIcon)
    }

    fun setDevForceHasPlus(override: Boolean?) {
        val effectiveTier = when (override) {
            true -> SubscriptionTier.Plus
            false -> SubscriptionTier.Free
            null -> store.realSubscriptionTier
        }
        val effectiveHasPlus = effectiveTier == SubscriptionTier.Plus
        val label = when (override) {
            true -> store.strings.settingsDevToolsPlusOn
            false -> store.strings.settingsDevToolsPlusOff
            null -> store.strings.settingsDevToolsForceNewYearAuto
        }
        val msg = "${store.strings.settingsDevToolsForcePlus}: $label ($effectiveTier)"
        store._state.update { cur ->
            val clampedQuality = if (!effectiveHasPlus && cur.audioQuality == 0) 1 else cur.audioQuality
            cur.copy(
                devForceHasPlus = override,
                hasPlus = effectiveHasPlus,
                subscriptionTier = effectiveTier,
                audioQuality = clampedQuality,
                devLastActionMessage = msg,
            )
        }
        store.api.setSubscriptionTier(effectiveTier)
        val st = store._state.value
        store.api.quality = if (!effectiveHasPlus && st.audioQuality == 0) 1 else st.audioQuality
        if (!effectiveHasPlus) {
            store.clearNonLocalPreloadedNextIfAny()
        }
    }

    fun setDevShowPerfOverlay(enabled: Boolean) {
        store._state.update { it.copy(devShowPerfOverlay = enabled) }
        store.persistSettingsNow()
    }

    fun setDevDisableProgressiveBlur(enabled: Boolean) {
        store._state.update { it.copy(devDisableProgressiveBlur = enabled) }
        store.persistSettingsNow()
    }

    fun setDevFullscreenCoverSpin(enabled: Boolean) {
        store._state.update {
            it.copy(
                devFullscreenCoverSpin = enabled,
                coverTransitionStyle = if (!enabled && it.coverTransitionStyle == CoverTransitionStyle.Spin) {
                    CoverTransitionStyle.DepthDissolve
                } else {
                    it.coverTransitionStyle
                },
            )
        }
        store.persistSettingsNow()
    }

    fun setDevFullscreenCoverSpinAttachedControls(enabled: Boolean) {
        store._state.update { it.copy(devFullscreenCoverSpinAttachedControls = enabled) }
        store.persistSettingsNow()
    }

    fun setDevNewFullscreenPlayer(enabled: Boolean) {
        store._state.update { it.copy(devNewFullscreenPlayer = enabled) }
        store.persistSettingsNow()
    }

    fun setDevSyncRelayUrl(url: String) {
        val trimmed = url.trim()
        val valueToSave = if (trimmed.isEmpty()) {
            ""
        } else {
            runCatching { com.yawave.app.sync.relay.normalizeRelayBaseUrl(trimmed) }.getOrElse { err ->
                showToast(err.message ?: "Некорректный URL сервера синхронизации")
                return
            }
        }
        store._state.update { it.copy(devSyncRelayUrl = valueToSave) }
        store.persistSettingsNow()
    }

    fun setDevSyncRelayApiKey(key: String) {
        store._state.update { it.copy(devSyncRelayApiKey = key.trim()) }
        store.persistSettingsNow()
    }

    fun setFullscreenV2PromoDismissed(dismissed: Boolean) {
        store._state.update { it.copy(fullscreenV2PromoDismissed = dismissed) }
        store.persistSettingsNow()
    }

    fun setFullscreenV2StageStyle(style: FullscreenV2StageStyle) {
        store._state.update { it.copy(fullscreenV2Settings = it.fullscreenV2Settings.copy(stageStyle = style)) }
        store.persistSettingsNow()
    }

    fun setFullscreenV2AutoHideHud(enabled: Boolean) {
        store._state.update { it.copy(fullscreenV2Settings = it.fullscreenV2Settings.copy(autoHideHud = enabled)) }
        store.persistSettingsNow()
    }

    fun setFullscreenV2LyricsFullscreen(enabled: Boolean) {
        store._state.update { it.copy(fullscreenV2Settings = it.fullscreenV2Settings.copy(lyricsFullscreen = enabled)) }
        store.persistSettingsNow()
    }

    fun setAutoSyncLyrics(enabled: Boolean) {
        store._state.update { it.copy(autoSyncLyrics = enabled) }
        store.persistSettingsNow()
        if (enabled) {
            store.maybeAutoSyncCurrentTrackLyrics()
        }
    }

    fun setDjAiAnalysisEnabled(enabled: Boolean) {
        store._state.update { it.copy(djAiAnalysisEnabled = enabled) }
        store.persistSettingsNow()
        if (enabled && !com.yawave.app.ai.dj.AiDjTrackAnalyzer.isReady()) {
            store.downloadAiModel(com.yawave.app.ai.AiModelId.DjMixAi)
        }
    }

    fun setKaraokeDefaultVocalLevel(level: Float) {
        val clamped = if (level.isFinite()) level.coerceIn(0f, 1f) else 0.15f
        val isKaraokeOn = store._state.value.karaokeActive
        store._state.update { st ->
            st.copy(
                karaokeDefaultVocalLevel = clamped,
                karaokeVocalLevel = if (st.karaokeActive) clamped else st.karaokeVocalLevel,
            )
        }
        if (isKaraokeOn) {
            store.audioPlayer?.setKaraokeVocalLevel(clamped)
        }
        store.persistSettingsDebounced()
    }

    fun reopenOnboarding() {
        store._state.update { it.copy(showOnboarding = true) }
    }

    fun devResetApiProtectionGuard() {
        store.api.protectionGuard.clearCooldownManually()
        val msg = store.strings.settingsDevToolsResetCooldownDone
        store._state.update { it.copy(devLastActionMessage = msg) }
        store.showToast(msg)
    }

}

internal fun formatStorageSizeBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe == 0L) return "0 B"
    if (safe < 1024L) return "$safe B"
    val kb = 1024L
    val mb = kb * 1024L
    val gb = mb * 1024L
    return when {
        safe < mb -> "${(safe + kb / 2L) / kb} KB"
        safe < gb -> {
            val tenths = ((safe * 10L) / mb).coerceAtLeast(1L)
            "${tenths / 10}.${tenths % 10} MB"
        }
        else -> {
            val tenths = ((safe * 10L) / gb).coerceAtLeast(1L)
            "${tenths / 10}.${tenths % 10} GB"
        }
    }
}
