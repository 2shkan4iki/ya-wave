package com.yawave.app.ui.state

import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.audio.AudioLoudness
import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.LandingParser
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.YnisonApi
import com.yawave.app.network.YnisonPlaying
import com.yawave.app.network.Fmt
import com.yawave.app.network.album
import com.yawave.app.network.artistBrief
import com.yawave.app.network.artistFull
import com.yawave.app.network.artistTracks
import com.yawave.app.network.chartTracks
import com.yawave.app.network.collection
import com.yawave.app.network.collectionTabs
import com.yawave.app.network.createPlaylist
import com.yawave.app.network.deletePlaylist
import com.yawave.app.network.dislike
import com.yawave.app.network.dislikeArtist
import com.yawave.app.network.dislikedArtists
import com.yawave.app.network.dislikedIds
import com.yawave.app.network.history
import com.yawave.app.network.landingBlock
import com.yawave.app.network.landingBlockEntities
import com.yawave.app.network.landingSkeleton
import com.yawave.app.network.like
import com.yawave.app.network.likeEntity
import com.yawave.app.network.likedAlbumIds
import com.yawave.app.network.likedPlaylistKeys
import com.yawave.app.network.addToPlaylist
import com.yawave.app.network.createVibeRoom
import com.yawave.app.network.exitVibeRoom
import com.yawave.app.network.likedArtists
import com.yawave.app.network.likedIds
import com.yawave.app.network.likedTracks
import com.yawave.app.network.likesCover
import com.yawave.app.network.lyricsFor
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.VibeRoom
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WaveSession
import com.yawave.app.network.pin
import com.yawave.app.network.pins
import com.yawave.app.network.playlist
import com.yawave.app.network.playlists
import com.yawave.app.network.search
import com.yawave.app.network.searchHistory
import com.yawave.app.network.searchLanding
import com.yawave.app.network.searchSuggest
import com.yawave.app.network.sendSearchFeedback
import com.yawave.app.network.waveSettings
import com.yawave.app.network.setPlaylistField
import com.yawave.app.network.similarTracks
import com.yawave.app.network.trackCredits
import com.yawave.app.network.trackFullInfo
import com.yawave.app.network.tracks
import com.yawave.app.network.trailer
import com.yawave.app.network.WaveHelpers
import com.yawave.app.network.waveSession
import com.yawave.app.network.waveSettingGroups
import com.yawave.app.network.wheel
import com.yawave.app.ui.components.isLikesTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

internal class SettingsController(
    private val store: AppStore,
) {
    private var toastJob: Job? = null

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

    fun setCrossfade(enabled: Boolean) {
        store._state.update {
            it.copy(
                crossfade = enabled,
                djMix = if (enabled) false else it.djMix,
            )
        }
        store.persistSettingsNow()
    }

    fun setCrossfadeSecs(secs: Int) {
        store._state.update { it.copy(crossfadeSecs = secs.coerceIn(1, 10)) }
        store.persistSettingsNow()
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

    fun setDisableAds(enabled: Boolean) {
        store._state.update { it.copy(disableAds = enabled) }
        store.persistSettingsNow()
    }

    fun setDjMix(enabled: Boolean) {
        store._state.update {
            it.copy(
                djMix = enabled,
                crossfade = if (enabled) false else it.crossfade,
            )
        }
        store.persistSettingsNow()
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
        if (!Regex("^#[0-9A-F]{6}$").matches(normalized)) return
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

    fun setPlayerBlurredBg(enabled: Boolean) {
        store._state.update { it.copy(playerBlurredBg = enabled) }
        store.persistSettingsNow()
    }

    fun setPlayerBeatPulse(enabled: Boolean) {
        if (enabled) {
            com.yawave.app.audio.requestAudioVisualizerPermissionIfNeeded()
        }
        store._state.update {
            it.copy(
                playerBeatPulse = enabled,
                playerCoverShake = if (!enabled) false else it.playerCoverShake,
            )
        }
        val cur = store._state.value
        com.yawave.app.audio.BassMeterBus.captureEnabled = cur.playerBeatPulse || cur.waveAuraPulse
        store.persistSettingsNow()
    }

    fun setPlayerCoverShake(enabled: Boolean) {
        store._state.update {
            if (!it.playerBeatPulse && enabled) it else it.copy(playerCoverShake = enabled)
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

    fun setWaveLiveAura(enabled: Boolean) {
        // Wave aura was removed from the Wave screen; always keep disabled.
        store._state.update { it.copy(waveLiveAura = false) }
        store.persistSettingsNow()
    }

    fun setWaveAuraPulse(enabled: Boolean) {
        if (enabled) {
            com.yawave.app.audio.requestAudioVisualizerPermissionIfNeeded()
        }
        store._state.update {
            if ((it.waveVideoClips || it.waveTrackCover) && enabled) {
                it
            } else {
                it.copy(waveAuraPulse = enabled)
            }
        }
        val cur = store._state.value
        com.yawave.app.audio.BassMeterBus.captureEnabled = cur.playerBeatPulse || cur.waveAuraPulse
        store.persistSettingsNow()
    }

    fun setWaveVideoClips(enabled: Boolean) {
        store._state.update {
            it.copy(
                waveVideoClips = enabled,
                waveLiveAura = if (enabled) false else it.waveLiveAura,
                waveAuraPulse = if (enabled) false else it.waveAuraPulse,
            )
        }
        store.persistSettingsNow()
    }

    fun setWaveTrackCover(enabled: Boolean) {
        store._state.update {
            it.copy(
                waveTrackCover = enabled,
                waveLiveAura = if (enabled) false else it.waveLiveAura,
                waveAuraPulse = if (enabled) false else it.waveAuraPulse,
            )
        }
        store.persistSettingsNow()
    }

    fun setSloplessEnabled(enabled: Boolean) {
        store._state.update {
            it.copy(
                sloplessEnabled = enabled,
                sloplessBlockEnabled = if (!enabled) false else it.sloplessBlockEnabled,
                sloplessAiTrackIds = if (enabled) it.sloplessAiTrackIds else emptySet(),
            )
        }
        store.persistSettingsNow()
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

    fun setSloplessMode(mode: SloplessMode) {
        store._state.update { it.copy(sloplessMode = mode) }
        store.persistSettingsNow()
        if (store._state.value.sloplessEnabled) {
            store.checkCurrentTrackSlopless()
        }
    }

    fun setSloplessArtistThreshold(percent: Int) {
        val valid = if (percent in setOf(5, 10, 25, 50)) percent else 10
        store._state.update { it.copy(sloplessArtistThreshold = valid) }
        store.persistSettingsNow()
        if (store._state.value.sloplessEnabled) {
            store.checkCurrentTrackSlopless()
        }
    }

    fun setUncensoredTracks(enabled: Boolean) {
        com.yawave.app.network.FckCensorService.enabled = enabled
        store._state.update { it.copy(uncensoredTracks = enabled) }
        store.persistSettingsNow()
        if (enabled) {
            store.preloadFckCensorCatalog()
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
        store._state.update { it.copy(bypass451 = enabled) }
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

    fun clearCache() {
        store._state.update {
            it.copy(
                landings = emptyMap(),
                search = SearchUiState(),
                artistPage = ArtistPageUiState(),
                myArtists = MyArtistsUiState(),
                history = HistoryUiState(),
                chart = ChartUiState(),
            )
        }
        showToast(store.strings.cacheCleared)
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

    fun setLogVolume(enabled: Boolean) {
        store._state.update { it.copy(logVolume = enabled) }
        store.audioPlayer?.setLoudness(if (enabled) AudioLoudness.Decibels else AudioLoudness.Square)
        store.persistSettingsNow()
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
        val q = quality.coerceIn(0, 2)
        val changed = store.api.quality != q
        store.api.quality = q
        store._state.update { it.copy(audioQuality = q) }
        store.persistSettingsNow()
        showToast(store.strings.qualityToast(q))
        if (changed && store.audioPlayer != null) {
            val p = store._state.value.player
            val current = p.currentTrack
            if (current != null) {
                store.startTrackPlayback(current, startPositionSec = p.positionSec)
            }
        }
    }

    fun openModal(modal: ActiveModal) {
        if (modal is ActiveModal.EditPlaylist && modal.playlist.kind == "3") return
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

}
