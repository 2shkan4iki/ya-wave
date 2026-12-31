package com.yawave.app.ui.state

import com.yawave.app.ai.translate.LyricsTranslationTarget
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.notifications.DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES
import com.yawave.app.notifications.normalizeNotificationCheckIntervalMinutes
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.v2.FullscreenV2StageStyle
import com.yawave.app.ui.shell.v2.V2_PLAYER_SCALE_DEFAULT_PERCENT
import com.yawave.app.ui.theme.ColorExtractor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PersistedArtist(
    val id: String = "",
    val name: String = "",
)

@Serializable
data class PersistedTrack(
    val id: String = "",
    val albumId: String? = null,
    val title: String = "",
    val version: String = "",
    val artists: String = "",
    val artistList: List<PersistedArtist> = emptyList(),
    val durationMs: Long = 0L,
    val cover: String? = null,
    val explicit: Boolean = false,
    val albumTitle: String = "",
    val colorR: Int? = null,
    val colorG: Int? = null,
    val colorB: Int? = null,
) {
    fun toTrack(): Track? {
        if (id.isBlank()) return null
        val rgb = if (colorR != null && colorG != null && colorB != null) {
            RgbColor(colorR, colorG, colorB)
        } else {
            null
        }
        return Track(
            id = id,
            albumId = albumId,
            title = title,
            version = version,
            artists = artists,
            artistList = artistList.map { Named(id = it.id, name = it.name) },
            durationMs = durationMs,
            cover = cover,
            explicit = explicit,
            albumTitle = albumTitle,
            color = rgb,
        )
    }

    companion object {
        fun fromTrack(track: Track): PersistedTrack = PersistedTrack(
            id = track.id,
            albumId = track.albumId,
            title = track.title,
            version = track.version,
            artists = track.artists,
            artistList = track.artistList.map { PersistedArtist(id = it.id, name = it.name) },
            durationMs = track.durationMs,
            cover = track.cover,
            explicit = track.explicit,
            albumTitle = track.albumTitle,
            colorR = track.color?.r,
            colorG = track.color?.g,
            colorB = track.color?.b,
        )
    }
}

const val WAVE_FPS_VSYNC = 0
const val DEFAULT_WAVE_FPS = 30
val WAVE_FPS_OPTIONS = listOf(15, 30, 60, 90, 120, 144, WAVE_FPS_VSYNC)

fun normalizeWaveFps(fps: Int): Int =
    if (fps in WAVE_FPS_OPTIONS) fps else DEFAULT_WAVE_FPS

internal fun defaultNotificationsEnabled(): Boolean = com.yawave.app.getPlatform().isMobile

@Serializable
data class PersistedSettings(
    val volume: Float = 0.8f,
    val muted: Boolean = false,
    val audioQuality: Int = 1,
    val eq: AudioEqSettings = AudioEqSettings(),
    val shuffle: Boolean = false,
    val repeatMode: String = RepeatMode.Off.name,
    val darkTheme: Boolean = true,
    val themeMode: String = "",
    val customAccent: Boolean = false,
    val waveAnimationStyle: String = WaveAnimationStyle.Original.name,
    val waveMotion: Boolean = true,
    val smoothMotion: Boolean = true,
    val hideNavTrends: Boolean = false,
    val hideNavConcerts: Boolean = false,
    val hideNavNonMusic: Boolean = false,
    val normalizeVolume: Boolean = false,
    val crossfade: Boolean = false,
    val crossfadeSecs: Int = 5,
    val addToEnd: Boolean = false,
    val allowExplicit: Boolean = true,
    val lessAi: Boolean = false,
    val autostart: Boolean = false,
    val runInBackground: Boolean = true,
    val lightMode: Boolean = false,
    val autoLightModeInGameMode: Boolean = true,
    val djMix: Boolean = false,
    val djSettings: DjMixSettings = DjMixSettings(),
    val trackColorAccent: Boolean = false,
    val accentColorHex: String = ColorExtractor.DEFAULT_ACCENT_HEX,
    val appIcon: String = AppIconVariant.Default.id,
    val appIconUserSelected: Boolean = false,
    val newYearThemeEnabled: Boolean = true,
    val playerBlurredBg: Boolean = true,
    val playerBeatPulse: Boolean = true,
    val playerCoverShake: Boolean = false,
    val playerPulseSharpness: Int = 25,
    val playerVideoClips: Boolean = false,
    val mixTransitionAnimation: Boolean = true,
    val coverTransitionStyle: String = CoverTransitionStyle.DepthDissolve.storageKey,
    val waveLiveAura: Boolean = false,
    val waveAuraPulse: Boolean = false,
    val waveVideoClips: Boolean = false,
    val waveTrackCover: Boolean = false,
    val waveFps: Int = DEFAULT_WAVE_FPS,
    val sloplessEnabled: Boolean = false,
    val sloplessBlockEnabled: Boolean = false,
    val sloplessHideFromLists: Boolean = false,
    val sloplessMode: String = SloplessMode.Balanced.name,
    val sloplessArtistThreshold: Int = 10,
    val uncensoredTracks: Boolean = true,
    val bypass451: Boolean = false,
    val bypass451Mode: String = Bypass451Mode.BuiltIn.name,
    val bypass451CustomUrl: String = "",
    val bypass451PromptShown: Boolean = false,
    val lang: String = "ru",
    val downloadSpeedLimitKbps: Int = 0,
    val maxParallelDownloads: Int = 2,
    val autoDownloadListened: Boolean = false,
    val offlineMode: Boolean = false,
    val sidebarCollapsed: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val lastTrack: PersistedTrack? = null,
    val lastPositionSec: Float = 0f,
    val lastPlayedAtMs: Long = 0L,
    val lastSourceTitle: String = "",
    val lastSourceHeader: String = "",
    val lastSourceTarget: String = "",
    val lastIsWaveQueue: Boolean = false,
    val lastWaveStation: String = "",
    val lastWaveOffline: Boolean = false,
    val lastQueue: List<PersistedTrack> = emptyList(),
    val lastQueueIndex: Int = 0,
    val hotkeys: Map<String, List<String>> = emptyMap(),
    val offlineRoomEnabled: Boolean = false,
    val offlineRoomTransportMode: String = OfflineRoomTransportMode.WIFI.name,
    val offlineRoomGuestPermissions: GuestPlaybackPermissions = GuestPlaybackPermissions(),
    val offlineRoomBluetoothOffsetMs: Long = 0L,
    val cloudSyncEnabled: Boolean = true,
    val cloudSyncPrivateGroup: Boolean = false,
    val cloudSyncDeviceName: String = "",
    val cloudSyncReportPlays: Boolean = true,
    val notificationsEnabled: Boolean = defaultNotificationsEnabled(),
    val notifyNewReleases: Boolean = true,
    val notifyReleasesFavoriteArtistsOnly: Boolean = true,
    val notifyConcerts: Boolean = true,
    val notifyPodcasts: Boolean = true,
    val notifyRecommendations: Boolean = false,
    val notifyTrackSwitch: Boolean = true,
    val notificationsCheckIntervalMinutes: Int = DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES,
    val devForceNewYearTheme: Boolean? = null,
    val devForceHasPlus: Boolean? = null,
    val devShowPerfOverlay: Boolean = false,
    val devDisableProgressiveBlur: Boolean = false,
    val devFullscreenCoverSpin: Boolean = false,
    val devFullscreenCoverSpinAttachedControls: Boolean = false,
    val devNewFullscreenPlayer: Boolean = false,
    val devSyncRelayUrl: String = "",
    val devSyncRelayApiKey: String = "",
    val fullscreenV2PromoDismissed: Boolean = false,
    val fullscreenV2StageStyle: String = FullscreenV2StageStyle.FluidGlass.storageKey,
    val fullscreenV2LyricsFullscreen: Boolean = false,
    val autoSyncLyrics: Boolean = false,
    val lyricsTranslationEnabled: Boolean = false,
    val lyricsTranslationTarget: String = LyricsTranslationTarget.Auto.storageKey,
    val djAiAnalysisEnabled: Boolean = true,
    val karaokeDefaultVocalLevel: Float = 0.15f,
    val fullscreenV2AutoHideHud: Boolean = true,
    val fullscreenV2HideControlsBackdrop: Boolean = true,
    val fullscreenV2ControlsProgressiveBlur: Boolean = false,
    val fullscreenV2PlayerScalePercent: Int = V2_PLAYER_SCALE_DEFAULT_PERCENT,
) {
    fun normalized(): PersistedSettings = copy(
        volume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 0.8f,
        audioQuality = audioQuality.coerceIn(0, 2),
        eq = eq.normalized(),
        repeatMode = parsedRepeatMode().name,
        themeMode = parsedThemeMode().name,
        waveAnimationStyle = parsedWaveAnimationStyle().name,
        crossfade = if (djMix) false else crossfade,
        crossfadeSecs = crossfadeSecs.coerceIn(1, 10),
        djSettings = djSettings.sanitized(),
        accentColorHex = accentColorHex.trim().let { hex ->
            when {
                hex.isEmpty() -> ColorExtractor.DEFAULT_ACCENT_HEX
                !customAccent && !trackColorAccent && hex.equals(ColorExtractor.LEGACY_DEFAULT_ACCENT_HEX, ignoreCase = true) ->
                    ColorExtractor.DEFAULT_ACCENT_HEX
                else -> hex
            }
        },
        playerPulseSharpness = playerPulseSharpness.coerceIn(0, 100),
        waveFps = normalizeWaveFps(waveFps),
        appIcon = parsedAppIcon().id,
        appIconUserSelected = appIconUserSelected || (parsedAppIcon() != AppIconVariant.Default && parsedAppIcon() != AppIconVariant.Winter),
        sloplessMode = parsedSloplessMode().name,
        sloplessArtistThreshold = if (sloplessArtistThreshold in setOf(5, 10, 25, 50)) sloplessArtistThreshold else 10,
        bypass451Mode = parsedBypass451Mode().name,
        bypass451CustomUrl = bypass451CustomUrl.trim(),
        lang = lang.trim().ifEmpty { "ru" },
        downloadSpeedLimitKbps = downloadSpeedLimitKbps.coerceAtLeast(0),
        maxParallelDownloads = (if (maxParallelDownloads <= 0) 2 else maxParallelDownloads).coerceIn(1, 4),
        lastPositionSec = if (lastPositionSec.isFinite() && lastPositionSec >= 0f) lastPositionSec else 0f,
        lastPlayedAtMs = lastPlayedAtMs.coerceAtLeast(0L),
        lastQueueIndex = lastQueueIndex.coerceAtLeast(0),
        hotkeys = serializeHotkeyBindings(resolveHotkeyBindings(hotkeys)),
        offlineRoomTransportMode = parsedOfflineRoomTransportMode().name,
        offlineRoomBluetoothOffsetMs = offlineRoomBluetoothOffsetMs.coerceIn(-300L, 300L),
        devSyncRelayUrl = devSyncRelayUrl.trim(),
        devSyncRelayApiKey = devSyncRelayApiKey.trim(),
        cloudSyncDeviceName = cloudSyncDeviceName.trim().take(64),
        notificationsCheckIntervalMinutes = normalizeNotificationCheckIntervalMinutes(notificationsCheckIntervalMinutes),
        fullscreenV2StageStyle = FullscreenV2StageStyle.fromStorageKey(fullscreenV2StageStyle).storageKey,
        lyricsTranslationTarget = parsedLyricsTranslationTarget().storageKey,
        karaokeDefaultVocalLevel = if (karaokeDefaultVocalLevel.isFinite()) karaokeDefaultVocalLevel.coerceIn(0f, 1f) else 0.15f,
        coverTransitionStyle = CoverTransitionStyle.fromStorageKey(coverTransitionStyle)
            .let { parsed ->
                if (!devFullscreenCoverSpin && parsed == CoverTransitionStyle.Spin) {
                    CoverTransitionStyle.DepthDissolve
                } else {
                    parsed
                }
            }
            .storageKey,
        fullscreenV2HideControlsBackdrop = true,
        fullscreenV2ControlsProgressiveBlur = false,
        fullscreenV2PlayerScalePercent = V2_PLAYER_SCALE_DEFAULT_PERCENT,
    )

    fun parsedRepeatMode(): RepeatMode =
        RepeatMode.entries.firstOrNull { it.name == repeatMode } ?: RepeatMode.Off

    fun parsedThemeMode(): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == themeMode }
            ?: if (darkTheme) ThemeMode.Dark else ThemeMode.Light

    fun parsedAppIcon(): AppIconVariant =
        AppIconVariant.fromId(appIcon)

    fun parsedWaveAnimationStyle(): WaveAnimationStyle =
        WaveAnimationStyle.entries.firstOrNull { it.name == waveAnimationStyle } ?: WaveAnimationStyle.Original

    fun parsedSloplessMode(): SloplessMode =
        SloplessMode.entries.firstOrNull { it.name == sloplessMode } ?: SloplessMode.Balanced

    fun parsedBypass451Mode(): Bypass451Mode =
        Bypass451Mode.entries.firstOrNull { it.name == bypass451Mode } ?: Bypass451Mode.BuiltIn

    fun parsedLyricsTranslationTarget(): LyricsTranslationTarget =
        LyricsTranslationTarget.fromStorageKey(lyricsTranslationTarget)

    fun parsedOfflineRoomTransportMode(isMobile: Boolean = true): OfflineRoomTransportMode {
        val parsed = OfflineRoomTransportMode.entries.firstOrNull { it.name == offlineRoomTransportMode }
            ?: OfflineRoomTransportMode.WIFI
        return effectiveOfflineRoomTransport(parsed, isMobile = isMobile)
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
            isLenient = true
        }

        fun decodeOrDefault(raw: String?): PersistedSettings {
            if (raw.isNullOrBlank()) return PersistedSettings()
            return runCatching {
                json.decodeFromString(serializer(), raw).normalized()
            }.getOrElse { PersistedSettings() }
        }

        fun encode(settings: PersistedSettings): String =
            json.encodeToString(serializer(), settings.normalized())
    }
}

interface AppSettingsStorage {
    fun load(): PersistedSettings
    fun save(settings: PersistedSettings)
}

expect fun createAppSettingsStorage(): AppSettingsStorage
