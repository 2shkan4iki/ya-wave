package com.yawave.app.ui.state

import androidx.compose.runtime.Immutable
import com.yawave.app.ai.translate.LyricsTranslationTarget
import com.yawave.app.getPlatform
import com.yawave.app.ui.theme.resolveEffectiveAppIcon
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.AutoDjTransitionPlan
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.notifications.DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES
import com.yawave.app.notifications.NotificationPermissionState
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineArtistMeta
import com.yawave.app.network.OfflineArtistSummary
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.HistoryDay
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.SearchLanding
import com.yawave.app.network.model.SearchResult
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.TrackInfo
import com.yawave.app.network.model.UserCollection
import com.yawave.app.network.model.WaveSettingGroup
import com.yawave.app.network.model.WheelItem
import com.yawave.app.network.ynison.YnisonDeviceType
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.v2.FullscreenV2Settings
import com.yawave.app.ui.theme.ColorExtractor

enum class RepeatMode { Off, All, One }

enum class PlayerSidePanel { None, Queue, Lyrics, Similar }

enum class WaveAnimationStyle { Original, Aura }
enum class WavePlaybackMode { Online, Offline }

enum class ThemeMode { System, Light, Dark }

enum class SloplessMode { Balanced, Paranoid, TrackOnly }

enum class Bypass451Mode { BuiltIn, Custom }

@Immutable
data class AccountProtectionBannerState(
    val kind: ProtectionEventKind,
    val blockedUntilEpochMs: Long,
    val captchaUrl: String? = null,
    val detailMessage: String? = null,
)

enum class CloudSyncConnectionState {
    Disconnected,
    Connecting,
    Connected,
    Reconnecting,
    Displaced,
    ProtocolV1Incompatible,
    PausedByProtection,
    Unauthorized,
}

enum class CloudSyncMode {
    Standard,
    PrivateGroup,
}

@Immutable
data class CloudSyncDeviceUi(
    val id: String,
    val title: String,
    val type: YnisonDeviceType,
    val appName: String,
    val isActive: Boolean,
    val isSelf: Boolean,
    val isOffline: Boolean,
    val volume: Float,
    val canBePlayer: Boolean,
    val canBeVolumeControlled: Boolean,
)

@Immutable
data class CloudSyncUiState(
    val enabled: Boolean = true,
    val connectionState: CloudSyncConnectionState = CloudSyncConnectionState.Disconnected,
    val mode: CloudSyncMode = CloudSyncMode.Standard,
    val myDeviceId: String = "",
    val myDeviceTitle: String = "",
    val activeDevice: CloudSyncDeviceUi? = null,
    val devices: List<CloudSyncDeviceUi> = emptyList(),
    val v1IncompatibleActiveDevice: Boolean = false,
    val lastErrorMessage: String? = null,
    val protectionRetryAtMs: Long? = null,
    val simultaneousPlaybackEnabled: Boolean = false,
) {
    val isRemoteControlling: Boolean
        get() = enabled &&
            connectionState == CloudSyncConnectionState.Connected &&
            mode == CloudSyncMode.Standard &&
            activeDevice != null &&
            !activeDevice.isSelf
}

@Immutable
data class PlayerUiState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val positionSec: Float = 0f,
    val formatLabel: String = "",
    val volume: Float = 0.8f,
    val muted: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val fullscreenOpen: Boolean = false,
    val sidePanel: PlayerSidePanel = PlayerSidePanel.None,
    val lyrics: Lyrics? = null,
    val lyricsLoading: Boolean = false,
    val lyricsAligning: Boolean = false,
    val lyricsAlignProgress: Float = 0f,
    val lyricsAlignError: String? = null,
    val similarTracks: List<Track> = emptyList(),
    val sourceTitle: String = "",
    val sourceHeader: String = "",
    val sourceTarget: String = "",
    val isWaveQueue: Boolean = false,
    val trailerMode: Boolean = false,
    val playbackSpeed: Float = 1f,
    val sleepTimerEndOfTrack: Boolean = false,
    val sleepTimerRemainingSec: Int? = null,
) {
    val currentTrack: Track? get() = queue.getOrNull(index)
    val durationSec: Float get() = ((currentTrack?.durationMs ?: 0L) / 1000f).coerceAtLeast(0f)
    val progress: Float get() = if (durationSec > 0f) (positionSec / durationSec).coerceIn(0f, 1f) else 0f
}

@Immutable
data class WaveUiState(
    val playbackMode: WavePlaybackMode = WavePlaybackMode.Online,
    val offlineCandidateCount: Int = 0,
    val wheel: List<WheelItem> = emptyList(),
    val selectedWheelIndex: Int = 0,
    val settingGroups: List<WaveSettingGroup> = emptyList(),
    val settingsLoading: Boolean = false,
    val settingsError: String? = null,
    val selectedSettings: Set<String> = emptySet(),
    val sessionId: String = "",
    val activeStation: String = "",
    val tracks: List<Track> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
) {
    val selectedItem: WheelItem? get() = wheel.getOrNull(selectedWheelIndex)
}

@Immutable
data class CollectionUiState(
    val data: UserCollection? = null,
    val selectedPlaylistTab: Int = 0,
    val selectedAlbumTab: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class CollectionSectionUiState(
    val block: String = "",
    val title: String = "",
    val tabs: List<Pair<String, List<Card>>> = emptyList(),
    val selectedTab: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class SearchUiState(
    val query: String = "",
    val selectedTab: Int = 0,
    val landing: SearchLanding? = null,
    val historyTracks: List<Track> = emptyList(),
    val historyCards: List<Card> = emptyList(),
    val historyLoading: Boolean = false,
    val suggestions: List<String> = emptyList(),
    val result: SearchResult? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class ListPageUiState(
    val target: String = "",
    val title: String = "",
    val subtitle: String = "",
    val covers: List<String> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val dislikedArtists: List<Artist> = emptyList(),
    val filterQuery: String = "",
    val album: Album? = null,
    val playlist: Playlist? = null,
    val isOwnPlaylist: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class ArtistPageUiState(
    val id: String = "",
    val data: ArtistFull? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class ArtistFamiliarUiState(
    val artistId: String = "",
    val artistName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val collectionTracks: List<Track> = emptyList(),
    val collectionAlbums: List<Album> = emptyList(),
    val waveTracks: List<Track> = emptyList(),
)

@Immutable
data class MyArtistsUiState(
    val artists: List<Artist> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class LandingPageUiState(
    val skeletonId: String = "",
    val skeleton: Skeleton? = null,
    val blocks: Map<String, LBlock> = emptyMap(),
    val selectedTab: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class HistoryUiState(
    val days: List<HistoryDay> = emptyList(),
    val selectedDayIndex: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class ChartUiState(
    val tracks: List<ChartTrack> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

@Immutable
data class TrailerSheetUiState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val headerTitle: String = "",
    val entityTitle: String = "",
    val coverUrl: String? = null,
    val tracks: List<Track> = emptyList(),
    val fullTracks: List<Track> = emptyList(),
    val fullSourceTitle: String = "",
    val fullSourceHeader: String = "",
    val error: String? = null,
)

@Immutable
data class TrackInfoPanelUiState(
    val track: Track,
    val album: Album? = null,
    val albumTrackCount: Int = 0,
    val lyrics: Lyrics? = null,
    val similarTracks: List<Track> = emptyList(),
    val info: TrackInfo? = null,
    val credits: List<Pair<String, String>> = emptyList(),
    val loading: Boolean = true,
)

@Immutable
sealed interface ActiveModal {
    data object AccountMenu : ActiveModal
    data class TrackMenu(val track: Track) : ActiveModal
    data class TrackAbout(
        val track: Track,
        val info: TrackInfo? = null,
        val credits: List<Pair<String, String>> = emptyList(),
        val loading: Boolean = true,
    ) : ActiveModal
    data object WaveTune : ActiveModal
    data object SoundSettings : ActiveModal
    data object Shortcuts : ActiveModal
    data object About : ActiveModal
    data object CreatePlaylist : ActiveModal
    data class EditPlaylist(val playlist: Playlist) : ActiveModal
    data class ConfirmLanguageChange(val targetLang: String) : ActiveModal
    data class TrackShareMenu(val track: Track) : ActiveModal
    data object OfflineRoomJoin : ActiveModal
    data class ImageViewer(
        val urls: List<String>,
        val initialIndex: Int = 0,
        val title: String? = null,
        val round: Boolean = false,
    ) : ActiveModal {
        val url: String
            get() = urls.getOrElse(initialIndex) { urls.firstOrNull().orEmpty() }
    }
}

enum class NavDirection {
    Tab,
    Forward,
    Back,
}

@Immutable
data class ActiveMixVisual(
    val id: Long,
    val outgoingColor: RgbColor?,
    val incomingColor: RgbColor?,
    val startedAtMs: Long,
    val durationMs: Long,
    val isDjMix: Boolean,
    val outgoingTrackId: String = "",
    val incomingTrackId: String = "",
    val isLeadIn: Boolean = false,
    val djStyle: com.yawave.app.audio.DjTransitionStyle? = null,
    val crossfadeStartedAtMs: Long = startedAtMs,
    val crossfadeDurationMs: Long = durationMs,
)

internal fun resolveEffectiveLightMode(
    lightMode: Boolean,
    autoLightModeInGameMode: Boolean,
    gameModeActive: Boolean,
    isDesktop: Boolean = getPlatform().isDesktop,
): Boolean = lightMode || (isDesktop && autoLightModeInGameMode && gameModeActive)

@Immutable
data class AppUiState(
    val offlineWaveSettings: com.yawave.app.offline.OfflineWaveSettings = com.yawave.app.offline.OfflineWaveSettings(),
    val route: AppRoute = AppRoute.Wave,
    val routeEntryId: Long = 1L,
    val previousRoute: AppRoute? = null,
    val previousRouteEntryId: Long? = null,
    val navDirection: NavDirection = NavDirection.Tab,
    val skipNextRouteAnimation: Boolean = false,
    val canBack: Boolean = false,
    val canForward: Boolean = false,
    val darkTheme: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.Dark,
    val customAccent: Boolean = false,
    val waveAnimationStyle: WaveAnimationStyle = WaveAnimationStyle.Original,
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
    val gameModeActive: Boolean = false,
    val djMix: Boolean = false,
    val djSettings: DjMixSettings = DjMixSettings(),
    val activeDjPlan: AutoDjTransitionPlan? = null,
    val djAnalysisInProgress: Boolean = false,
    val trackColorAccent: Boolean = false,
    val accentColorHex: String = ColorExtractor.DEFAULT_ACCENT_HEX,
    val appIcon: AppIconVariant = AppIconVariant.Default,
    val appIconUserSelected: Boolean = false,
    val newYearThemeEnabled: Boolean = true,
    val isNewYearSeason: Boolean = false,
    val playerBlurredBg: Boolean = true,
    val playerBeatPulse: Boolean = true,
    val playerCoverShake: Boolean = false,
    val playerPulseSharpness: Int = 25,
    val playerVideoClips: Boolean = false,
    val mixTransitionAnimation: Boolean = true,
    val coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    val activeMixVisual: ActiveMixVisual? = null,
    val waveLiveAura: Boolean = false,
    val waveAuraPulse: Boolean = false,
    val waveVideoClips: Boolean = false,
    val waveTrackCover: Boolean = false,
    val waveFps: Int = DEFAULT_WAVE_FPS,
    val sloplessEnabled: Boolean = false,
    val sloplessBlockEnabled: Boolean = false,
    val sloplessHideFromLists: Boolean = false,
    val sloplessMode: SloplessMode = SloplessMode.Balanced,
    val sloplessArtistThreshold: Int = 10,
    val sloplessAiTrackIds: Set<String> = emptySet(),
    val sloplessAiArtistIds: Set<String> = emptySet(),
    val uncensoredTracks: Boolean = true,
    val bypass451: Boolean = false,
    val bypass451Mode: Bypass451Mode = Bypass451Mode.BuiltIn,
    val bypass451CustomUrl: String = "",
    val bypass451PromptShown: Boolean = false,
    val lang: String = "ru",
    val audioQuality: Int = 1,
    val eq: AudioEqSettings = AudioEqSettings(),
    val sidebarCollapsed: Boolean = false,
    val showOnboarding: Boolean = false,
    val uid: String = "",
    val accountName: String = "",
    val accountLogin: String = "",
    val avatarUrl: String? = null,
    val likesCover: String? = null,
    val hasPlus: Boolean = false,
    val subscriptionTier: SubscriptionTier = SubscriptionTier.Unknown,
    val protectionBanner: AccountProtectionBannerState? = null,
    val pins: List<Pin> = emptyList(),
    val likedTrackIds: Set<String> = emptySet(),
    val dislikedTrackIds: Set<String> = emptySet(),
    val likedAlbumIds: Set<String> = emptySet(),
    val likedPlaylistKeys: Set<String> = emptySet(),
    val likedArtistIds: Set<String> = emptySet(),
    val dislikedArtistIds: Set<String> = emptySet(),
    val userPlaylists: List<Playlist> = emptyList(),
    val downloadedTracks: List<Track> = emptyList(),
    val downloadedTrackIds: Set<String> = emptySet(),
    val downloadedTrackMetas: List<OfflineTrackMeta> = emptyList(),
    val downloadedPlaylists: List<OfflinePlaylistMeta> = emptyList(),
    val downloadedAlbums: List<OfflineAlbumMeta> = emptyList(),
    val downloadedArtists: List<OfflineArtistSummary> = emptyList(),
    val downloadedArtistMetas: List<OfflineArtistMeta> = emptyList(),
    val downloadingArtistIds: Set<String> = emptySet(),
    val downloadingTrackIds: Set<String> = emptySet(),
    val queuedDownloadTrackIds: Set<String> = emptySet(),
    val downloadProgressByTrackId: Map<String, Float> = emptyMap(),
    val downloadSpeedLimitKbps: Int = 0,
    val maxParallelDownloads: Int = 2,
    val autoDownloadListened: Boolean = false,
    val autoSyncLyrics: Boolean = false,
    val lyricsTranslationEnabled: Boolean = false,
    val lyricsTranslationTarget: LyricsTranslationTarget = LyricsTranslationTarget.Auto,
    val lyricsTranslationVisible: Boolean = false,
    val lyricsTranslations: Map<String, String> = emptyMap(),
    val lyricsVisibleLines: Set<String> = emptySet(),
    val translatingSingleLine: String? = null,
    val lyricsTranslating: Boolean = false,
    val lyricsTranslateProgress: Float = 0f,
    val lyricsTranslateError: String? = null,
    val djAiAnalysisEnabled: Boolean = true,
    val karaokeDefaultVocalLevel: Float = 0.15f,
    val karaokeActive: Boolean = false,
    val karaokeVocalLevel: Float = 1.0f,
    val karaokeSeparating: Boolean = false,
    val karaokeProgress: Float = 0f,
    val karaokeError: String? = null,
    val karaokeReadyTrackId: String? = null,
    val offlineMode: Boolean = false,
    val manualOfflineMode: Boolean = false,
    val autoOfflineMode: Boolean = false,
    val offlinePromptDismissed: Boolean = false,
    val networkAvailable: Boolean = true,
    val offlineSizeBytes: Long = 0L,
    val storageBreakdown: AppStorageBreakdown = AppStorageBreakdown(),
    val player: PlayerUiState = PlayerUiState(),
    val wave: WaveUiState = WaveUiState(),
    val collection: CollectionUiState = CollectionUiState(),
    val collectionSection: CollectionSectionUiState = CollectionSectionUiState(),
    val search: SearchUiState = SearchUiState(),
    val listPage: ListPageUiState = ListPageUiState(),
    val artistPage: ArtistPageUiState = ArtistPageUiState(),
    val artistFamiliar: ArtistFamiliarUiState = ArtistFamiliarUiState(),
    val myArtists: MyArtistsUiState = MyArtistsUiState(),
    val landings: Map<String, LandingPageUiState> = emptyMap(),
    val cachedListPages: Map<String, ListPageUiState> = emptyMap(),
    val cachedArtistPages: Map<String, ArtistPageUiState> = emptyMap(),
    val cachedCollectionSections: Map<String, CollectionSectionUiState> = emptyMap(),
    val cachedArtistFamiliar: Map<String, ArtistFamiliarUiState> = emptyMap(),
    val history: HistoryUiState = HistoryUiState(),
    val chart: ChartUiState = ChartUiState(),
    val activeModal: ActiveModal? = null,
    val trailerSheet: TrailerSheetUiState = TrailerSheetUiState(),
    val trackInfoPanel: TrackInfoPanelUiState? = null,
    val hotkeys: Map<HotkeyAction, List<String?>> = defaultHotkeyBindings(),
    val capturingHotkey: Pair<HotkeyAction, Int>? = null,
    val toast: String? = null,
    val offlineRoomEnabled: Boolean = false,
    val offlineRoomTransportMode: OfflineRoomTransportMode = OfflineRoomTransportMode.WIFI,
    val offlineRoomGuestPermissions: GuestPlaybackPermissions = GuestPlaybackPermissions(),
    val offlineRoomBluetoothOffsetMs: Long = 0L,
    val isSyncRoomGuest: Boolean = false,
    val syncRoomTransitionStartSec: Float? = null,
    val syncRoomTransitionStartAuthoritative: Boolean = false,
    val cloudSync: CloudSyncUiState = CloudSyncUiState(),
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
    val notificationPermissionState: NotificationPermissionState = NotificationPermissionState.NotDetermined,
    val notificationsChecking: Boolean = false,
    val notificationsLastCheckResult: String? = null,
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
    val fullscreenV2Settings: FullscreenV2Settings = FullscreenV2Settings(),
    val devLastActionMessage: String? = null,
) {
    val showOfflineModePrompt: Boolean
        get() = !networkAvailable && !offlineMode && !offlinePromptDismissed

    val isNewYearThemeActive: Boolean
        get() = devForceNewYearTheme ?: (isNewYearSeason && newYearThemeEnabled)

    val effectiveLightMode: Boolean
        get() = resolveEffectiveLightMode(
            lightMode = lightMode,
            autoLightModeInGameMode = autoLightModeInGameMode,
            gameModeActive = gameModeActive,
        )

    val effectiveAppIcon: AppIconVariant
        get() = resolveEffectiveAppIcon(
            appIcon = appIcon,
            appIconUserSelected = appIconUserSelected,
            isNewYearThemeActive = isNewYearThemeActive,
        )

    val activeWaveColor: RgbColor?
        get() = player.currentTrack?.color ?: wave.selectedItem?.color

    val resolvedLikesCover: String?
        get() = pins.firstOrNull { isLikesTarget(it.target) && !it.cover.isNullOrBlank() }?.cover
            ?: likesCover?.takeIf { it.isNotBlank() }
            ?: collection.data?.likesCover?.takeIf { it.isNotBlank() }

    private val pinnedTargetSet: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        pins.mapTo(HashSet(pins.size)) { it.target }
    }

    private val hasLikesPin: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        pins.any { isLikesTarget(it.target) }
    }

    fun isTargetPinned(target: String): Boolean =
        if (isLikesTarget(target)) {
            target in pinnedTargetSet || hasLikesPin
        } else {
            target in pinnedTargetSet
        }

    /**
     * Returns a snapshot of this state configured for [targetRoute], substituting
     * cached page state if available (used for swipe-back previous-route rendering).
     */
    fun stateForRoute(targetRoute: AppRoute): AppUiState = when (targetRoute) {
        is AppRoute.ListPage -> copy(
            route = targetRoute,
            listPage = cachedListPages[targetRoute.target] ?: listPage,
        )
        is AppRoute.Artist -> copy(
            route = targetRoute,
            artistPage = cachedArtistPages[targetRoute.id] ?: artistPage,
        )
        is AppRoute.CollectionSection -> copy(
            route = targetRoute,
            collectionSection = cachedCollectionSections[targetRoute.block] ?: collectionSection,
        )
        is AppRoute.ArtistFamiliar -> copy(
            route = targetRoute,
            artistFamiliar = cachedArtistFamiliar[targetRoute.artistId] ?: artistFamiliar,
        )
        else -> copy(route = targetRoute)
    }
}
