package com.yawave.app.ui.state

import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelManager
import com.yawave.app.ai.AiModelState
import com.yawave.app.ai.dj.AiDjTrackAnalyzer
import com.yawave.app.ai.karaoke.KaraokeStemSeparator
import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.AutoDjPlanner
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixOutMode
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.audio.PlatformTrackAnalyzer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.audio.resolveEffectiveNormalizationGainDb
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.getPlatform
import com.yawave.app.notifications.hasAnyNotificationCategoryEnabled
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.LandingParser
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineArtistMeta
import com.yawave.app.network.OfflineArtwork
import com.yawave.app.network.OfflineCollectionsIndex
import com.yawave.app.network.OfflineCollectionsStore
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflineLyricsData
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflinePendingTrack
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.ProtectionBlockScope
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.RequestClass
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.YnisonApi
import com.yawave.app.network.YnisonPlaying
import com.yawave.app.network.reporting.PlayChangeReason
import com.yawave.app.network.reporting.PlayReportingTransport
import com.yawave.app.network.ynison.AdoptedRemoteQueue
import com.yawave.app.network.ynison.YnisonPhonotekaEntity
import com.yawave.app.network.ynison.YnisonPlayerCommand
import com.yawave.app.network.ynison.YnisonQueueMapper
import com.yawave.app.network.ynison.YnisonShuffleMode
import com.yawave.app.network.ynison.YnisonSocketConnector
import com.yawave.app.network.ynison.YnisonTrackRef
import com.yawave.app.network.ynison.YnisonTrackSource
import com.yawave.app.network.album
import com.yawave.app.network.artistBrief
import com.yawave.app.network.artistTracks
import com.yawave.app.network.buildDownloadedAlbums
import com.yawave.app.network.buildDownloadedArtists
import com.yawave.app.network.buildDownloadedPlaylists
import com.yawave.app.network.collection
import com.yawave.app.network.createVibeRoom
import com.yawave.app.network.dislikedArtists
import com.yawave.app.network.dislikedIds
import com.yawave.app.network.history
import com.yawave.app.network.likedAlbumIds
import com.yawave.app.network.likedArtists
import com.yawave.app.network.likedIds
import com.yawave.app.network.likedPlaylistKeys
import com.yawave.app.network.likedTracks
import com.yawave.app.network.likesCover
import com.yawave.app.network.localAlbumCoverUri
import com.yawave.app.network.localArtistCoverUri
import com.yawave.app.network.localTrackCoverUri
import com.yawave.app.network.lyricsFor
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.hasMeaningfulSyncedLyrics
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.VibeRoom
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.hasMeaningfulContent
import com.yawave.app.network.model.pic
import com.yawave.app.network.model.resolveSubscriptionTier
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.network.pin
import com.yawave.app.network.pins
import com.yawave.app.network.playlist
import com.yawave.app.network.playlistByUuid
import com.yawave.app.network.playlists
import com.yawave.app.network.runSuspendCatching
import com.yawave.app.network.search
import com.yawave.app.network.similarTracks
import com.yawave.app.network.trackCredits
import com.yawave.app.network.trackFullInfo
import com.yawave.app.network.tracks
import com.yawave.app.network.trailer
import com.yawave.app.network.wheel
import com.yawave.app.offline.OfflineReserveRuntime
import com.yawave.app.offline.OfflineWaveFeedback
import com.yawave.app.offline.OfflineWaveFeedbackType
import com.yawave.app.offline.OfflineWaveStore
import com.yawave.app.offline.createOfflineReserveStagingFile
import com.yawave.app.offline.createOfflineWaveStore
import com.yawave.app.offline.reactions.OfflineReactionStorage
import com.yawave.app.offline.reactions.OfflineReactions
import com.yawave.app.offline.reactions.createOfflineReactionStorage
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.sync.transport.TransportKind
import com.yawave.app.sync.ui.GuestActionFeedback
import com.yawave.app.sync.ui.GuestRequestSubmitResult
import com.yawave.app.sync.ui.HostApprovedGuestAction
import com.yawave.app.sync.ui.SyncRoomController
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.computeTransitionStartSec
import com.yawave.app.ui.shell.v2.FullscreenV2Settings
import com.yawave.app.ui.shell.v2.FullscreenV2StageStyle
import com.yawave.app.ui.shell.v2.V2_PLAYER_SCALE_DEFAULT_PERCENT
import com.yawave.app.ui.theme.CoverColorSampler
import com.yawave.app.ui.theme.isNewYearSeasonNow
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement

const val TRAILER_PREVIEW_LIMIT_MS = 30_000L
private const val PRELOAD_TTL_MS = 12L * 60L * 1000L
private const val ACCOUNT_STATUS_REFRESH_INTERVAL_MS = 6L * 3_600_000L
private const val MAX_TRACK_PROFILES = 16
private const val MIX_VISUAL_LEAD_IN_SEC = 3.5f

internal fun mergeExpandedQueue(
    currentQueue: List<Track>,
    currentIndex: Int,
    fullTracks: List<Track>,
): Pair<List<Track>, Int> {
    if (fullTracks.isEmpty()) return currentQueue to currentIndex
    val deduped = fullTracks.distinctBy { it.id }
    val currentTrack = currentQueue.getOrNull(currentIndex) ?: return deduped to 0
    val foundIndex = deduped.indexOfFirst { it.id == currentTrack.id }
    return if (foundIndex >= 0) {
        deduped to foundIndex
    } else {
        (listOf(currentTrack) + deduped) to 0
    }
}

data class MediaTimelineState(
    val positionSec: Float = 0f,
    val playbackRate: Float = 1f,
    val isBuffering: Boolean = false,
    val syncEpoch: Long = 0L,
)

class AppStore(
    val api: YaMusicApi,
    scope: CoroutineScope,
    initialAccount: AccountStatusResult? = null,
    internal val audioPlayer: AudioPlayer? = null,
    private val settingsStorage: AppSettingsStorage? = null,
    initialNetworkAvailable: Boolean = true,
    private val ynisonFetcher: (suspend () -> YnisonPlaying?)? = null,
    private val urlOpener: (String) -> Boolean = ::openBrowserUrl,
    internal val offlineWaveStorage: OfflineWaveStore = createOfflineWaveStore(),
    offlineReactionStorage: OfflineReactionStorage = createOfflineReactionStorage(),
    internal val offlineWaveCandidates: (() -> List<Track>)? = null,
    internal val onReloadApp: () -> Unit = {},
    internal val offlineWaveDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    initialScreenLocked: Boolean = false,
    private val isScreenLockedProvider: (() -> Boolean)? = null,
    initialIsNewYearSeason: Boolean = isNewYearSeasonNow(),
    internal val sloplessClient: io.ktor.client.HttpClient? = null,
    initialStatusVerified: Boolean = initialAccount != null,
    private val onAccountStatusRefreshed: ((AccountStatusResult) -> Unit)? = null,
    private val ynisonConnector: YnisonSocketConnector? = null,
    private val playReportingTransport: PlayReportingTransport? = null,
    private val enableCloudSync: Boolean = ynisonConnector != null ||
        (audioPlayer != null && ynisonFetcher == null && !isTestScopeContext(scope)),
    private val cloudSyncClockMs: () -> Long = ::currentEpochMillis,
    private val cloudSyncIsMobile: () -> Boolean = { getPlatform().isMobile },
) {
    internal val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val isTestScope: Boolean =
        scope.coroutineContext[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true
    private val isImmediatePersistenceScope: Boolean = isTestScope ||
        scope.coroutineContext[ContinuationInterceptor]?.toString()?.contains("Unconfined") == true
    internal val ioDispatcher: CoroutineDispatcher =
        if (isTestScope) (scope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher) else offlineIoDispatcher
    @Volatile
    private var released = false
    private var screenLocked: Boolean = initialScreenLocked

    private fun isEffectivelyScreenLocked(): Boolean =
        isScreenLockedProvider?.invoke() ?: screenLocked
    internal var reactionEditGeneration = 0L
    private val router = AppRouter(AppRoute.Wave)

    private val initialSettings: PersistedSettings =
        settingsStorage?.load()?.normalized() ?: PersistedSettings()
    private val initialTier: SubscriptionTier =
        initialAccount.resolveSubscriptionTier(initialStatusVerified)
    internal var realSubscriptionTier: SubscriptionTier = initialTier
    private val effectiveInitialTier: SubscriptionTier = when (initialSettings.devForceHasPlus) {
        true -> SubscriptionTier.Plus
        false -> SubscriptionTier.Free
        null -> initialTier
    }
    private val initialUiAudioQuality: Int =
        if (effectiveInitialTier == SubscriptionTier.Free && initialSettings.audioQuality == 0) {
            1
        } else {
            initialSettings.audioQuality
        }
    private var lastAccountStatusRefreshMs: Long =
        if (initialStatusVerified) currentEpochMillis() else 0L
    private var accountStatusRefreshJob: Job? = null
    private var protectionObserverJob: Job? = null
    private var protectionBannerClearJob: Job? = null

    private val initialRestoredQueue: List<Track> = initialSettings.lastQueue
        .mapNotNull { it.toTrack() }
        .ifEmpty { listOfNotNull(initialSettings.lastTrack?.toTrack()) }
    private val initialRestoredIndex: Int = if (initialRestoredQueue.isNotEmpty()) {
        initialSettings.lastQueueIndex.coerceIn(0, initialRestoredQueue.lastIndex)
    } else {
        -1
    }
    private val initialRestoredTrack: Track? = initialRestoredQueue.getOrNull(initialRestoredIndex)
    private var lastPlayedAtMs: Long = initialSettings.lastPlayedAtMs
    private var lastPeriodicPersistAtMs: Long = 0L
    private val artistBriefCache = MutableStateFlow<Map<String, ArtistFull>>(emptyMap())
    private val artistBriefLock = Mutex()
    private val artistBriefMissingCache = LinkedHashSet<String>()
    private val inFlightArtistBriefs = LinkedHashMap<String, CompletableDeferred<ArtistFull?>>()
    private val coverBytesCacheLock = Mutex()
    private val coverBytesCache = LinkedHashMap<String, ByteArray>()

    private val initialPlayerBlurredBg: Boolean =
        if (getPlatform().isMobile) true else initialSettings.playerBlurredBg

    internal val _state = MutableStateFlow(
        AppUiState(
            routeEntryId = router.currentEntryId,
            previousRouteEntryId = router.previousEntryId,
            darkTheme = initialSettings.darkTheme,
            themeMode = initialSettings.parsedThemeMode(),
            customAccent = initialSettings.customAccent,
            waveAnimationStyle = initialSettings.parsedWaveAnimationStyle(),
            waveMotion = initialSettings.waveMotion,
            smoothMotion = initialSettings.smoothMotion,
            hideNavTrends = initialSettings.hideNavTrends,
            hideNavConcerts = initialSettings.hideNavConcerts,
            hideNavNonMusic = initialSettings.hideNavNonMusic,
            normalizeVolume = initialSettings.normalizeVolume,
            crossfade = initialSettings.crossfade,
            crossfadeSecs = initialSettings.crossfadeSecs,
            addToEnd = initialSettings.addToEnd,
            allowExplicit = initialSettings.allowExplicit,
            lessAi = initialSettings.lessAi,
            autostart = initialSettings.autostart,
            runInBackground = initialSettings.runInBackground,
            lightMode = initialSettings.lightMode,
            autoLightModeInGameMode = if (getPlatform().isDesktop) initialSettings.autoLightModeInGameMode else false,
            disableAiInLightMode = initialSettings.disableAiInLightMode,
            djMix = initialSettings.djMix,
            djSettings = initialSettings.djSettings.sanitized(),
            trackColorAccent = initialSettings.trackColorAccent,
            accentColorHex = initialSettings.accentColorHex,
            appIcon = initialSettings.parsedAppIcon(),
            appIconUserSelected = initialSettings.appIconUserSelected,
            newYearThemeEnabled = initialSettings.newYearThemeEnabled,
            isNewYearSeason = initialIsNewYearSeason,
            playerBlurredBg = initialPlayerBlurredBg,
            playerBeatPulse = initialSettings.playerBeatPulse,
            playerCoverShake = if (getPlatform().isMobile) false else initialSettings.playerCoverShake,
            playerPulseSharpness = initialSettings.playerPulseSharpness,
            playerVideoClips = initialSettings.playerVideoClips,
            mixTransitionAnimation = initialSettings.mixTransitionAnimation,
            coverTransitionStyle = CoverTransitionStyle.fromStorageKey(initialSettings.coverTransitionStyle)
                .let { parsed ->
                    if (parsed == CoverTransitionStyle.Spin && !initialSettings.devFullscreenCoverSpin) {
                        CoverTransitionStyle.DepthDissolve
                    } else {
                        parsed
                    }
                },
            waveLiveAura = false,
            waveAuraPulse = initialSettings.waveAuraPulse,
            waveVideoClips = initialSettings.waveVideoClips,
            waveTrackCover = initialSettings.waveTrackCover,
            waveFps = normalizeWaveFps(initialSettings.waveFps),
            sloplessEnabled = initialSettings.sloplessEnabled,
            sloplessBlockEnabled = initialSettings.sloplessBlockEnabled,
            sloplessHideFromLists = initialSettings.sloplessHideFromLists,
            sloplessMode = initialSettings.parsedSloplessMode(),
            sloplessArtistThreshold = initialSettings.sloplessArtistThreshold,
            uncensoredTracks = initialSettings.uncensoredTracks,
            bypass451 = initialSettings.bypass451,
            bypass451Mode = initialSettings.parsedBypass451Mode(),
            bypass451CustomUrl = initialSettings.bypass451CustomUrl,
            bypass451PromptShown = initialSettings.bypass451PromptShown,
            lang = initialSettings.lang,
            downloadSpeedLimitKbps = initialSettings.downloadSpeedLimitKbps,
            maxParallelDownloads = initialSettings.maxParallelDownloads,
            autoDownloadListened = initialSettings.autoDownloadListened,
            autoSyncLyrics = initialSettings.autoSyncLyrics,
            djAiAnalysisEnabled = initialSettings.djAiAnalysisEnabled,
            karaokeDefaultVocalLevel = initialSettings.karaokeDefaultVocalLevel,
            karaokeActive = initialSettings.karaokeEnabled,
            karaokeVocalLevel = if (initialSettings.karaokeEnabled) initialSettings.karaokeDefaultVocalLevel else 1.0f,
            offlineMode = initialSettings.offlineMode,
            manualOfflineMode = initialSettings.offlineMode,
            autoOfflineMode = false,
            offlinePromptDismissed = false,
            networkAvailable = initialNetworkAvailable,
            audioQuality = initialUiAudioQuality,
            eq = initialSettings.eq,
            sidebarCollapsed = initialSettings.sidebarCollapsed,
            showOnboarding = OnboardingLaunchConfig.forceShowOnboarding ||
                    (settingsStorage != null && !initialSettings.onboardingCompleted),
            hotkeys = resolveHotkeyBindings(initialSettings.hotkeys),
            offlineRoomEnabled = initialSettings.offlineRoomEnabled,
            offlineRoomTransportMode = initialSettings.parsedOfflineRoomTransportMode(getPlatform().isMobile),
            offlineRoomGuestPermissions = initialSettings.offlineRoomGuestPermissions,
            offlineRoomBluetoothOffsetMs = initialSettings.offlineRoomBluetoothOffsetMs,
            cloudSyncEnabled = initialSettings.cloudSyncEnabled,
            cloudSyncPrivateGroup = initialSettings.cloudSyncPrivateGroup,
            cloudSyncDeviceName = initialSettings.cloudSyncDeviceName,
            cloudSyncReportPlays = initialSettings.cloudSyncReportPlays,
            notificationsEnabled = initialSettings.notificationsEnabled,
            notifyNewReleases = initialSettings.notifyNewReleases,
            notifyReleasesFavoriteArtistsOnly = initialSettings.notifyReleasesFavoriteArtistsOnly,
            notifyConcerts = initialSettings.notifyConcerts,
            notifyPodcasts = initialSettings.notifyPodcasts,
            notifyRecommendations = initialSettings.notifyRecommendations,
            notifyTrackSwitch = initialSettings.notifyTrackSwitch,
            notificationsCheckIntervalMinutes = initialSettings.notificationsCheckIntervalMinutes,
            devForceNewYearTheme = initialSettings.devForceNewYearTheme,
            devForceHasPlus = initialSettings.devForceHasPlus,
            devShowPerfOverlay = initialSettings.devShowPerfOverlay,
            devDisableProgressiveBlur = initialSettings.devDisableProgressiveBlur,
            devFullscreenCoverSpin = initialSettings.devFullscreenCoverSpin,
            devFullscreenCoverSpinAttachedControls = initialSettings.devFullscreenCoverSpinAttachedControls,
            devNewFullscreenPlayer = initialSettings.devNewFullscreenPlayer,
            devSyncRelayUrl = initialSettings.devSyncRelayUrl,
            devSyncRelayApiKey = initialSettings.devSyncRelayApiKey,
            fullscreenV2PromoDismissed = initialSettings.fullscreenV2PromoDismissed,
            fullscreenV2Settings = FullscreenV2Settings(
                stageStyle = FullscreenV2StageStyle.fromStorageKey(initialSettings.fullscreenV2StageStyle),
                lyricsFullscreen = initialSettings.fullscreenV2LyricsFullscreen,
                autoHideHud = initialSettings.fullscreenV2AutoHideHud,
                hideControlsBackdrop = true,
                controlsProgressiveBlur = false,
                playerScalePercent = V2_PLAYER_SCALE_DEFAULT_PERCENT,
            ),
            uid = initialAccount?.account?.uid?.toString().orEmpty(),
            accountName = initialAccount?.account?.displayName?.takeIf { it.isNotBlank() }
                ?: initialAccount?.account?.login.orEmpty(),
            accountLogin = initialAccount?.account?.login.orEmpty(),
            hasPlus = effectiveInitialTier == SubscriptionTier.Plus,
            subscriptionTier = effectiveInitialTier,
            player = PlayerUiState(
                queue = initialRestoredQueue,
                index = if (initialRestoredQueue.isNotEmpty()) initialRestoredIndex else 0,
                isPlaying = false,
                positionSec = if (initialRestoredTrack != null && initialRestoredTrack.durationMs > 0L) {
                    initialSettings.lastPositionSec.coerceIn(0f, initialRestoredTrack.durationMs / 1000f)
                } else {
                    0f
                },
                sourceTitle = initialSettings.lastSourceTitle,
                sourceHeader = initialSettings.lastSourceHeader,
                sourceTarget = initialSettings.lastSourceTarget,
                isWaveQueue = initialSettings.lastIsWaveQueue,
                volume = initialSettings.volume,
                muted = initialSettings.muted,
                shuffle = if (initialSettings.lastIsWaveQueue) false else initialSettings.shuffle,
                repeatMode = initialSettings.parsedRepeatMode(),
            ),
            wave = WaveUiState(
                activeStation = if (initialSettings.lastIsWaveQueue) initialSettings.lastWaveStation else "",
                playbackMode = if (initialSettings.lastWaveOffline) WavePlaybackMode.Offline else WavePlaybackMode.Online,
            ),
        ),
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()
    private val _playbackPositionSec = MutableStateFlow(_state.value.player.positionSec)
    val playbackPositionSec: StateFlow<Float> = _playbackPositionSec.asStateFlow()
    private val _mediaTimeline = MutableStateFlow(MediaTimelineState(positionSec = _state.value.player.positionSec))
    val mediaTimeline: StateFlow<MediaTimelineState> = _mediaTimeline.asStateFlow()
    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()

    val trackProfiles: StateFlow<Map<String, TrackAudioProfile>> get() = trackProfileCache
    private val settingsWriteMutex = Mutex()
    internal val strings: com.yawave.app.ui.i18n.AppStrings
        get() = com.yawave.app.ui.i18n.stringsForLang(_state.value.lang)
    internal val offlineReactions: OfflineReactions? = _state.value.uid.takeIf { it.isNotBlank() }
        ?.let { OfflineReactions(offlineReactionStorage, it) }
    internal val offlineReserve = _state.value.uid.takeIf { it.isNotBlank() }?.let { uid ->
        OfflineReserveRuntime(uid, api, this.scope, offlineWaveStorage,
            canRun = {
                !released &&
                    !_state.value.offlineMode &&
                    _state.value.networkAvailable &&
                    !api.protectionGuard.isBlocked(RequestClass.BackgroundAuto) &&
                    _state.value.downloadingTrackIds.isEmpty() &&
                    _state.value.queuedDownloadTrackIds.isEmpty()
            },
            isAccountActive = { !released && _state.value.uid == uid },
            isManualDownloadActive = {
                _state.value.downloadingTrackIds.isNotEmpty() || _state.value.queuedDownloadTrackIds.isNotEmpty()
            },
            onCatalogChanged = {
                scope.launch {
                    if (!released) {
                        refreshOfflineDownloads()
                        _state.value.player.currentTrack?.id?.let(::maybeSwitchCurrentTrackToOfflineFile)
                    }
                }
            },
            onSettings = { settings -> _state.update { it.copy(offlineWaveSettings = settings) } },
            speedLimitKbps = { _state.value.downloadSpeedLimitKbps },
            uncensoredTracks = { _state.value.uncensoredTracks },
        )
    }

    private val settingsController = SettingsController(this)
    internal val waveController = WaveController(this)
    private val libraryController = LibraryController(this)
    private val pagesController = PagesController(this)
    val syncRoomController = SyncRoomController(
        audioPlayer = audioPlayer,
        parentScope = this.scope,
        accountUidProvider = { _state.value.uid },
        offlineMusicStore = OfflineMusicStore,
        isPlayingProvider = { _state.value.player.isPlaying },
        hostDisplayNameProvider = {
            _state.value.accountName.ifBlank { _state.value.accountLogin }.ifBlank { "Хост YaWave" }
        },
        initialFeatureEnabled = initialSettings.offlineRoomEnabled,
        initialBluetoothOffsetMs = initialSettings.offlineRoomBluetoothOffsetMs,
        initialGuestPermissions = initialSettings.offlineRoomGuestPermissions,
        guestDisplayNameProvider = {
            _state.value.accountName.ifBlank { _state.value.accountLogin }.ifBlank { "Гость" }
        },
        offlineModeProvider = { _state.value.offlineMode },
        networkAvailableProvider = { _state.value.networkAvailable },
        onlineStreamResolver = ::resolveSyncOnlineStream,
        initialDjSettings = SyncRoomDjSettings(
            djMix = initialSettings.djMix,
            djSettings = initialSettings.djSettings.sanitized(),
            crossfade = initialSettings.crossfade,
            crossfadeSecs = initialSettings.crossfadeSecs,
        ),
        relayBaseUrlProvider = {
            com.yawave.app.sync.relay.resolveEffectiveRelayBaseUrl(_state.value.devSyncRelayUrl)
        },
        relayApiKeyProvider = {
            com.yawave.app.sync.relay.resolveEffectiveRelayApiKey(
                devApiKeyOverride = _state.value.devSyncRelayApiKey,
                devUrlOverride = _state.value.devSyncRelayUrl,
            )
        },
    )
    val cloudSyncController = CloudSyncController(
        store = this,
        enabled = enableCloudSync,
        connector = ynisonConnector,
        playReportingTransport = playReportingTransport,
        clockMs = cloudSyncClockMs,
        isMobileProvider = cloudSyncIsMobile,
    )

    private var tickerJob: Job? = null
    private var audioObserverJob: Job? = null
    private var syncGuestObserverJob: Job? = null
    private var syncGuestFeedbackJob: Job? = null
    @Volatile
    private var isProjectingGuestQueue: Boolean = false
    @Volatile
    private var savedGuestLocalDjSettings: SyncRoomDjSettings? = null
    private var lastHandledGuestTransitionEventId: Long = 0L
    private var streamLoadJob: Job? = null
    private var mirroredLoadingTrackId: String? = null
    internal var wavePlayJob: Job? = null
    internal var waveMoreJob: Job? = null
    internal var waveSettingsJob: Job? = null
    private var queueExpandJob: Job? = null
    private var queueSourceGeneration: Long = 0L
    private var expandingQueueGeneration: Long = -1L
    private var expandedQueueGeneration: Long = -1L
    private var settingsSaveJob: Job? = null
    internal val notificationSeenStore: com.yawave.app.notifications.NotificationSeenStore =
        com.yawave.app.notifications.createNotificationSeenStore()
    private var notificationPollJob: Job? = null

    private var playbackGeneration: Long = 0L
    internal var playbackPauseGeneration: Long = 0L
    private var lastTrackSwitchAtMs: Long = 0L
    private var lastSwitchedTrackId: String? = null
    private var feedbackSequence = 0L
    private var startedFeedbackGeneration = -1L
    private var terminalFeedbackGeneration = -1L
    private var listenedMs = 0L
    private var listeningSince: kotlin.time.TimeMark? = null
    private var expectedAudioInstance = 0L
    private var playbackWatchdog: Job? = null
    private var activePlaybackFile: String? = null
    private val outgoingPlaybackFiles = mutableSetOf<String>()
    private var playbackFileReleaseJob: Job? = null
    internal var waveGeneration: Long = 0L
    internal var activeWaveSessionId: String = ""
    internal var activeWaveStation: String =
        if (initialSettings.lastIsWaveQueue) initialSettings.lastWaveStation else ""
    internal var pendingWaveAdvance: Boolean = false
    internal val pendingWaveFeedbacks = mutableListOf<JsonElement>()
    private var activeAudioGen: Long = -1L
    private var trackEndedHandledForGen: Long = -1L
    private var crossfadeTriggeredForGen: Long = -1L
    private var crossfadeActiveUntilMs: Long = 0L

    internal fun isCrossfadeActive(): Boolean = currentEpochMillis() < crossfadeActiveUntilMs
    private var bufferingStartedAtMs: Long = 0L
    private var mixVisualGen: Long = 0L
    private var mixVisualClearJob: Job? = null
    private var mixVisualNextColorJob: Job? = null
    private var trailerLimitHandledForGen: Long = -1L
    private var sloplessCheckJob: Job? = null
    private var sloplessListJob: Job? = null
    private var sloplessArtistListJob: Job? = null
    private val observedSloplessTracks = LinkedHashMap<String, Track>()
    private val pendingSloplessTracks = LinkedHashMap<String, Track>()
    private val observedSloplessArtistIds = LinkedHashSet<String>()
    private val pendingSloplessArtistIds = LinkedHashSet<String>()
    private var sleepTimerJob: Job? = null
    private val trackProfileCache = MutableStateFlow<Map<String, TrackAudioProfile>>(emptyMap())
    private var currentTrackResolvedUrl: Pair<String, String>? = null
    private var currentTrackAnalysisJob: Job? = null
    private var currentAnalysisTrackId: String? = null
    private var lyricsAlignJob: Job? = null
    private var lyricsAlignTrackId: String? = null
    private var karaokeSeparateJob: Job? = null
    private var karaokeSeparateTrackId: String? = null
    val lyricsModelState: StateFlow<com.yawave.app.lyrics.LyricsModelState>
        get() = com.yawave.app.lyrics.LyricsModelManager.state
    val aiModelStates: StateFlow<Map<AiModelId, AiModelState>> = AiModelManager.states
    private var nextTrackAnalysisJob: Job? = null
    private var nextAnalysisTrackId: String? = null
    private var djMixOutBypassedForGen: Long = -1L
    private data class PreloadedTrackStream(
        val trackId: String,
        val url: String,
        val formatLabel: String,
        val expectFlac: Boolean,
        val isLocal: Boolean,
        val quality: Int,
        val uncensoredTracks: Boolean,
        val offlineMode: Boolean,
        val resolvedAtMs: Long,
        val fallbackUrls: List<String> = emptyList(),
    )

    private var preloadedNext: PreloadedTrackStream? = null
    private var preloadNextJob: Job? = null
    private var metadataJob: Job? = null
    private var preloadPendingTrackId: String? = null
    private var preloadPendingQuality: Int = -1
    private var preloadPendingUncensored: Boolean = false
    private var preloadPendingOffline: Boolean = false
    private var preloadedTriggeredForGen: Long = -1L
    private val remainingUncensoredUrls = ArrayDeque<String>()
    private var activeUncensoredUrl: String? = null
    private var currentStreamExpectsFlac: Boolean = false
    private var flacFallbackAttemptedForGen: Long = -1L
    private var pendingSeekSec: Float? = null
    internal var shuffleOrder: List<Int> = emptyList()

    init {
        com.yawave.app.lyrics.LyricsModelManager.refreshState()
        AiModelManager.refreshAll()
        api.offlineMode = _state.value.offlineMode
        api.setSubscriptionTier(effectiveInitialTier)
        api.quality = if (!effectiveInitialTier.isConfirmedPlus && initialUiAudioQuality == 0) 1 else initialUiAudioQuality
        api.setLang(initialSettings.lang)
        api.addToEnd = initialSettings.addToEnd
        api.allowExplicit = initialSettings.allowExplicit
        api.lessAi = initialSettings.lessAi
        com.yawave.app.network.FckCensorService.enabled = initialSettings.uncensoredTracks
        com.yawave.app.audio.BassMeterBus.setSharpnessPercent(initialSettings.playerPulseSharpness)
        val initialUi = _state.value
        com.yawave.app.audio.BassMeterBus.captureEnabled =
            (!initialUi.effectiveLightMode && (initialUi.playerBeatPulse || initialUi.waveAuraPulse)) ||
            (initialUi.djMix && initialUi.djSettings.requiresAudioAnalysis())
        settingsController.applyBypass451ToApi()
        com.yawave.app.PlatformAppIcon.apply(initialUi.effectiveAppIcon)
        api.onAutoBypass451 = {
            if (!_state.value.bypass451 || !_state.value.bypass451PromptShown) {
                _state.update { it.copy(bypass451 = true, bypass451PromptShown = true) }
                persistSettingsNow()
            }
        }
        if (initialSettings.uncensoredTracks && !_state.value.offlineMode) {
            preloadFckCensorCatalog()
        }
        if (settingsStorage != null) {
            refreshNotificationSchedule()
        }
        val initialUid = _state.value.uid
        if (initialUid.isNotBlank()) {
            api.protectionGuard.onCooldownChanged = { untilEpochMs, kind ->
                if (!released && _state.value.uid == initialUid) {
                    scope.launch {
                        runCatching {
                            offlineWaveStorage.update(initialUid) { snap ->
                                snap.copy(
                                    apiCooldownUntilMs = untilEpochMs,
                                    apiCooldownKind = if (untilEpochMs > 0L && kind != ProtectionEventKind.None) kind.name else "",
                                )
                            }
                        }
                    }
                }
            }
            scope.launch {
                val snap = runCatching { offlineWaveStorage.load(initialUid) }.getOrNull() ?: return@launch
                val kind = ProtectionEventKind.entries.firstOrNull { it.name == snap.apiCooldownKind }
                    ?: ProtectionEventKind.None
                if (snap.apiCooldownUntilMs > 0L && kind != ProtectionEventKind.None) {
                    api.protectionGuard.restorePersistedCooldown(snap.apiCooldownUntilMs, kind)
                }
            }
        }
        protectionObserverJob = scope.launch {
            api.protectionGuard.state.collect { guardState ->
                protectionBannerClearJob?.cancel()
                protectionBannerClearJob = null
                val now = currentEpochMillis()
                val isActive = guardState.activeEvent != ProtectionEventKind.None &&
                    guardState.blockedUntilEpochMs > now
                if (isActive) {
                    val banner = AccountProtectionBannerState(
                        kind = guardState.activeEvent,
                        blockedUntilEpochMs = guardState.blockedUntilEpochMs,
                        captchaUrl = guardState.captchaUrl,
                        detailMessage = guardState.detailMessage,
                    )
                    _state.update { it.copy(protectionBanner = banner) }
                    if (guardState.blockScope == ProtectionBlockScope.GlobalApi) {
                        offlineReserve?.pause()
                        if (preloadedNext?.isLocal == false || preloadNextJob?.isActive == true) {
                            clearPreloadedNext()
                        }
                    }
                    val waitMs = (guardState.blockedUntilEpochMs - now).coerceAtLeast(1L)
                    protectionBannerClearJob = scope.launch {
                        delay(waitMs)
                        val latest = api.protectionGuard.state.value
                        if (latest.blockedUntilEpochMs <= currentEpochMillis()) {
                            _state.update { it.copy(protectionBanner = null) }
                        }
                    }
                } else if (_state.value.protectionBanner != null) {
                    _state.update { it.copy(protectionBanner = null) }
                }
            }
        }
        scope.launch {
            _state
                .map { it.player.currentTrack }
                .distinctUntilChanged { a, b ->
                    a?.id == b?.id && a?.color == b?.color && a?.cover == b?.cover
                }
                .collectLatest { t ->
                    if (t == null || t.color != null || t.cover.isNullOrBlank()) return@collectLatest
                    val url = t.coverUrl(50) ?: return@collectLatest
                    val rgb = CoverColorSampler.sample(api.client, url) ?: return@collectLatest
                    _state.update { s ->
                        val updatedActiveMix = s.activeMixVisual?.let { mix ->
                            if (mix.incomingColor == null && s.player.currentTrack?.id == t.id) {
                                mix.copy(incomingColor = rgb)
                            } else {
                                mix
                            }
                        }
                        s.copy(
                            player = s.player.copy(
                                queue = s.player.queue.map { q ->
                                    if (q.id == t.id && q.color == null) q.copy(color = rgb) else q
                                },
                            ),
                            activeMixVisual = updatedActiveMix,
                        )
                    }
                }
        }
        if (audioPlayer != null) {
            val st = _state.value
            val p = st.player
            audioPlayer.setNormalizeVolume(st.normalizeVolume)
            p.currentTrack?.let { cur ->
                audioPlayer.setTrackNormalizationGainDb(resolveNormalizationGainDbFor(cur))
            }
            audioPlayer.setEqualizer(st.eq)
            audioPlayer.setDjSettings(st.djSettings, st.djMix)
            audioPlayer.setVolume(p.volume)
            audioPlayer.setMuted(p.muted)
            audioObserverJob = scope.launch {
                audioPlayer.state.collect(::onAudioStateChanged)
            }
        }
        scope.launch {
            _state
                .map { st ->
                    val p = st.player
                    if (p.isWaveQueue && p.isPlaying && !p.trailerMode) {
                        computeNextIndex(p, reshuffleOnWrap = false)?.let { p.queue.getOrNull(it)?.id }
                    } else {
                        null
                    }
                }
                .distinctUntilChanged()
                .collect { nextId ->
                    if (nextId != null && preloadedTriggeredForGen == playbackGeneration) {
                        scheduleNextTrackPreload()
                    }
                    recomputeActiveDjPlan()
                    if (nextId != null) {
                        scheduleNextTrackAnalysisIfNeeded()
                    }
                }
        }
        if (initialRestoredQueue.isNotEmpty()) {
            recomputeActiveDjPlan()
            scheduleNextTrackAnalysisIfNeeded()
        }
        syncRoomController.onExecuteHostGuestAction = ::executeHostApprovedGuestAction
        scope.launch {
            syncRoomController.state
                .map {
                    if (it.isActive && it.role == SyncRole.HOST && it.transportKind != null) {
                        it.roomId to it.transportKind
                    } else {
                        null
                    }
                }
                .distinctUntilChanged()
                .collect { hostKey ->
                    if (hostKey != null) {
                        restoreGuestLocalDjSettingsIfNeeded()
                        syncHostDjSettingsToRoom()
                        syncHostQueueToRoom()
                        prepareCurrentTrackForHostRoom()
                    }
                }
        }
        startSyncGuestObserver()
        syncGuestFeedbackJob = scope.launch {
            syncRoomController.guestActionFeedback.collect(::handleGuestActionFeedback)
        }
        scope.launch {
            syncRoomController.state
                .map { Triple(it.isActive, it.role, it.transportKind != null) }
                .distinctUntilChanged()
                .collect { cloudSyncController.onSyncRoomStateChanged() }
        }
        cloudSyncController.startIfAllowed()
    }

    fun trimMemoryCaches() {
        artistBriefCache.value = emptyMap()
        scope.launch {
            artistBriefLock.withLock { artistBriefMissingCache.clear() }
            coverBytesCacheLock.withLock { coverBytesCache.clear() }
        }
        observedSloplessTracks.clear()
        com.yawave.app.network.SloplessService.clearCache()
        cloudSyncController.clearTrackCache()
        api.lrclib.clearCache()
        CoverColorSampler.clearCache()
        OfflineCollectionsStore.invalidateCache()
        router.trimHistoryPayloads()
        if (!com.yawave.app.ai.AiInferenceCoordinator.isBusy) {
            scope.launch(ioDispatcher) {
                com.yawave.app.ai.AiInferenceCoordinator.tryReleaseIdleSessions()
            }
        }
        _state.update { st ->
            val activeLandingId = when (val r = st.route) {
                AppRoute.Trends -> "main"
                AppRoute.Concerts -> "concerts"
                AppRoute.NonMusic -> "non_music"
                is AppRoute.Landing -> r.skeletonId
                else -> null
            }
            val retainedLandings = if (activeLandingId != null) {
                st.landings[activeLandingId]?.let { mapOf(activeLandingId to it) } ?: emptyMap()
            } else {
                emptyMap()
            }
            st.copy(
                landings = retainedLandings,
                cachedListPages = emptyMap(),
                cachedArtistPages = emptyMap(),
                cachedCollectionSections = emptyMap(),
                cachedArtistFamiliar = emptyMap(),
            )
        }
    }

    fun updateAccountStatus(accountStatus: AccountStatusResult, verified: Boolean = true) {
        if (released) return
        val tier = accountStatus.resolveSubscriptionTier(verified)
        realSubscriptionTier = tier
        val effectiveTier = when (_state.value.devForceHasPlus) {
            true -> SubscriptionTier.Plus
            false -> SubscriptionTier.Free
            null -> tier
        }
        val newDisplayName = accountStatus.account?.displayName?.takeIf { it.isNotBlank() }
        val newLogin = accountStatus.account?.login?.takeIf { it.isNotBlank() }
        val resolvedName = newDisplayName ?: newLogin
        _state.update { st ->
            val clampedQuality = if (effectiveTier == SubscriptionTier.Free && st.audioQuality == 0) 1 else st.audioQuality
            st.copy(
                subscriptionTier = effectiveTier,
                hasPlus = effectiveTier == SubscriptionTier.Plus,
                audioQuality = clampedQuality,
                accountName = resolvedName ?: st.accountName,
                accountLogin = newLogin ?: st.accountLogin,
            )
        }
        api.setSubscriptionTier(effectiveTier)
        val curQuality = _state.value.audioQuality
        api.quality = if (!effectiveTier.isConfirmedPlus && curQuality == 0) 1 else curQuality
        if (effectiveTier != SubscriptionTier.Plus) {
            if (preloadedNext?.isLocal == false || preloadNextJob?.isActive == true) {
                clearPreloadedNext()
            }
            com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
        } else {
            val st = _state.value
            if (!st.offlineMode && st.networkAvailable && !api.protectionGuard.isBlocked(RequestClass.BackgroundAuto)) {
                offlineReserve?.resume()
            }
            com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
        }
        cloudSyncController.onAuthStateChanged(api.token.isNotBlank())
    }

    fun refreshAccountStatusIfStale(force: Boolean = false) {
        if (released) return
        val st = _state.value
        if (st.uid.isBlank() || st.offlineMode || !st.networkAvailable || api.protectionGuard.isBlocked(RequestClass.Interactive)) {
            return
        }
        val token = api.token
        if (token.isBlank()) return
        val now = currentEpochMillis()
        if (!force && now - lastAccountStatusRefreshMs < ACCOUNT_STATUS_REFRESH_INTERVAL_MS) return
        if (accountStatusRefreshJob?.isActive == true) return
        accountStatusRefreshJob = scope.launch {
            api.getAccountStatus(token).onSuccess { status ->
                if (released) return@onSuccess
                lastAccountStatusRefreshMs = currentEpochMillis()
                updateAccountStatus(status, verified = true)
                onAccountStatusRefreshed?.invoke(status)
            }
        }
    }

    fun retryAfterProtectionCooldown() {
        api.protectionGuard.clearCooldownManually()
        protectionBannerClearJob?.cancel()
        protectionBannerClearJob = null
        _state.update { it.copy(protectionBanner = null) }
        if (!_state.value.offlineMode && _state.value.networkAvailable) {
            resumePendingOfflineDownloads()
        }
    }

    fun openCaptchaVerification() {
        val url = _state.value.protectionBanner?.captchaUrl
            ?.takeIf { it.isNotBlank() }
            ?: "https://music.yandex.ru"
        runCatching { urlOpener(url) }
    }

    internal fun localizedProtectionMessage(err: ApiProtectionException): String {
        val now = currentEpochMillis()
        return when (err) {
            is ApiProtectionException.RateLimited -> {
                val secs = (((err.retryAtEpochMs ?: (now + err.retryAfterMs)) - now).coerceAtLeast(0L) + 999L) / 1_000L
                strings.protectionRateLimitSubtitle(secs.coerceAtLeast(1L))
            }
            is ApiProtectionException.CaptchaRequired -> strings.protectionCaptchaSubtitle
            is ApiProtectionException.AccessRestricted -> strings.protectionRestrictedSubtitle
            is ApiProtectionException.WaveShadowbanned -> strings.protectionWaveShadowbanSubtitle
            is ApiProtectionException.AdSubstituted -> strings.adSubstitutedError
            is ApiProtectionException.SubscriptionRequired -> err.message ?: strings.protectionRestrictedSubtitle
            is ApiProtectionException.CooldownActive -> {
                val secs = (((err.retryAtEpochMs ?: now) - now).coerceAtLeast(0L) + 999L) / 1_000L
                when (err.kind) {
                    ProtectionEventKind.RateLimited -> strings.protectionRateLimitSubtitle(secs.coerceAtLeast(1L))
                    ProtectionEventKind.CaptchaRequired -> strings.protectionCaptchaSubtitle
                    ProtectionEventKind.AccessRestricted -> strings.protectionRestrictedSubtitle
                    ProtectionEventKind.WaveShadowbanned -> strings.protectionWaveShadowbanSubtitle
                    ProtectionEventKind.None -> err.message ?: strings.protectionRestrictedSubtitle
                }
            }
            is ApiProtectionException.Unauthorized,
            is ApiProtectionException.UnavailableForLegalReasons,
            -> err.message ?: strings.protectionRestrictedSubtitle
        }
    }

    fun release() {
        val wasReleased = released
        released = true
        api.protectionGuard.onCooldownChanged = null
        protectionObserverJob?.cancel()
        protectionObserverJob = null
        protectionBannerClearJob?.cancel()
        protectionBannerClearJob = null
        accountStatusRefreshJob?.cancel()
        accountStatusRefreshJob = null
        offlineReserve?.close()
        waveGeneration++
        wavePlayJob?.cancel()
        waveSettingsJob?.cancel()
        tickerJob?.cancel()
        sleepTimerJob?.cancel()
        sloplessCheckJob?.cancel()
        sloplessListJob?.cancel()
        sloplessArtistListJob?.cancel()
        streamLoadJob?.cancel()
        waveMoreJob?.cancel()
        audioObserverJob?.cancel()
        syncGuestObserverJob?.cancel()
        syncGuestObserverJob = null
        syncGuestFeedbackJob?.cancel()
        syncGuestFeedbackJob = null
        syncRoomController.onExecuteHostGuestAction = null
        cloudSyncController.release(releaseActivity = true)
        currentTrackAnalysisJob?.cancel()
        currentTrackAnalysisJob = null
        nextTrackAnalysisJob?.cancel()
        nextTrackAnalysisJob = null
        lyricsAlignJob?.cancel()
        lyricsAlignJob = null
        lyricsAlignTrackId = null
        karaokeSeparateJob?.cancel()
        karaokeSeparateJob = null
        karaokeSeparateTrackId = null
        settingsSaveJob?.cancel()
        notificationPollJob?.cancel()
        notificationPollJob = null
        pendingPersistGeneration++
        pendingQueuePersistJob?.cancel()
        pendingQueuePersistJob = null
        if (!wasReleased) {
            val remaining = pendingDownloadRequests()
            if (remaining.isNotEmpty()) {
                OfflineCollectionsStore.savePendingTracks(
                    tracks = remaining.map { it.track },
                    automaticTrackIds = remaining.filter { it.automatic }.mapTo(HashSet()) { it.track.id },
                )
            }
        }
        activeDownloadJobs.values.toList().forEach { it.cancel() }
        activeDownloadJobs.clear()
        activeDownloadRequests.clear()
        artistDownloadPrepareJobs.values.toList().forEach { it.cancel() }
        artistDownloadPrepareJobs.clear()
        offlineDownloadQueue.clear()
        retryableFailedRequests.clear()
        offlineBatchSaved = 0
        offlineBatchTotal = 0
        offlineBatchFailed = 0
        offlineBatchHasManualDownloads = false
        lastCompletedDownloadTitle = ""
        lastCompletedDownloadArtist = ""
        notifyOfflineDownloadBridge(isActive = false, force = true)
        persistSettingsNow(synchronous = true)
        clearPreloadedNext()
        crossfadeActiveUntilMs = 0L
        clearMixVisual()
        remainingUncensoredUrls.clear()
        activeUncensoredUrl = null
        audioPlayer?.stop()
        DjTelemetryBus.resetTrack()
        releasePlaybackFiles()
        syncRoomController.release()
        scope.cancel()
    }

    internal fun currentPersistedSettings(): PersistedSettings {
        val st = _state.value
        val p = st.player
        val queueWindowStart = (p.index - 15).coerceAtLeast(0)
        val queueWindowEnd = (queueWindowStart + 60).coerceAtMost(p.queue.size)
        val savedQueue = if (p.queue.isNotEmpty() && p.index in p.queue.indices) {
            p.queue.subList(queueWindowStart, queueWindowEnd).map(PersistedTrack::fromTrack)
        } else {
            emptyList()
        }
        val savedQueueIndex =
            if (savedQueue.isNotEmpty()) (p.index - queueWindowStart).coerceIn(0, savedQueue.lastIndex) else 0
        val persistedDj = savedGuestLocalDjSettings
        return PersistedSettings(
            volume = p.volume,
            muted = p.muted,
            audioQuality = st.audioQuality,
            eq = st.eq,
            shuffle = p.shuffle,
            repeatMode = p.repeatMode.name,
            darkTheme = st.darkTheme,
            themeMode = st.themeMode.name,
            customAccent = st.customAccent,
            waveAnimationStyle = st.waveAnimationStyle.name,
            waveMotion = st.waveMotion,
            smoothMotion = st.smoothMotion,
            hideNavTrends = st.hideNavTrends,
            hideNavConcerts = st.hideNavConcerts,
            hideNavNonMusic = st.hideNavNonMusic,
            normalizeVolume = st.normalizeVolume,
            crossfade = persistedDj?.crossfade ?: st.crossfade,
            crossfadeSecs = persistedDj?.crossfadeSecs ?: st.crossfadeSecs,
            addToEnd = st.addToEnd,
            allowExplicit = st.allowExplicit,
            lessAi = st.lessAi,
            autostart = st.autostart,
            runInBackground = st.runInBackground,
            lightMode = st.lightMode,
            autoLightModeInGameMode = if (getPlatform().isDesktop) st.autoLightModeInGameMode else false,
            disableAiInLightMode = st.disableAiInLightMode,
            djMix = persistedDj?.djMix ?: st.djMix,
            djSettings = (persistedDj?.djSettings ?: st.djSettings).sanitized(),
            trackColorAccent = st.trackColorAccent,
            accentColorHex = st.accentColorHex,
            appIcon = st.appIcon.id,
            appIconUserSelected = st.appIconUserSelected,
            newYearThemeEnabled = st.newYearThemeEnabled,
            playerBlurredBg = if (getPlatform().isMobile) true else st.playerBlurredBg,
            playerBeatPulse = st.playerBeatPulse,
            playerCoverShake = if (getPlatform().isMobile) false else st.playerCoverShake,
            playerPulseSharpness = st.playerPulseSharpness,
            playerVideoClips = st.playerVideoClips,
            mixTransitionAnimation = st.mixTransitionAnimation,
            coverTransitionStyle = st.coverTransitionStyle.storageKey,
            waveLiveAura = st.waveLiveAura,
            waveAuraPulse = st.waveAuraPulse,
            waveVideoClips = st.waveVideoClips,
            waveTrackCover = st.waveTrackCover,
            waveFps = normalizeWaveFps(st.waveFps),
            sloplessEnabled = st.sloplessEnabled,
            sloplessBlockEnabled = st.sloplessBlockEnabled,
            sloplessHideFromLists = st.sloplessHideFromLists,
            sloplessMode = st.sloplessMode.name,
            sloplessArtistThreshold = st.sloplessArtistThreshold,
            uncensoredTracks = st.uncensoredTracks,
            bypass451 = st.bypass451,
            bypass451Mode = st.bypass451Mode.name,
            bypass451CustomUrl = st.bypass451CustomUrl,
            bypass451PromptShown = st.bypass451PromptShown,
            lang = st.lang,
            downloadSpeedLimitKbps = st.downloadSpeedLimitKbps,
            maxParallelDownloads = st.maxParallelDownloads,
            autoDownloadListened = st.autoDownloadListened,
            autoSyncLyrics = st.autoSyncLyrics,
            djAiAnalysisEnabled = st.djAiAnalysisEnabled,
            karaokeEnabled = st.karaokeActive,
            karaokeDefaultVocalLevel = st.karaokeDefaultVocalLevel,
            offlineMode = st.manualOfflineMode,
            sidebarCollapsed = st.sidebarCollapsed,
            onboardingCompleted = !st.showOnboarding,
            lastTrack = p.currentTrack?.let(PersistedTrack::fromTrack),
            lastPositionSec = _playbackPositionSec.value,
            lastPlayedAtMs = lastPlayedAtMs,
            lastSourceTitle = p.sourceTitle,
            lastSourceHeader = p.sourceHeader,
            lastSourceTarget = p.sourceTarget,
            lastIsWaveQueue = p.isWaveQueue,
            lastWaveStation = if (p.isWaveQueue) activeWaveStation.ifBlank { st.wave.activeStation } else "",
            lastWaveOffline = p.isWaveQueue && st.wave.playbackMode == WavePlaybackMode.Offline,
            lastQueue = savedQueue,
            lastQueueIndex = savedQueueIndex,
            hotkeys = serializeHotkeyBindings(st.hotkeys),
            offlineRoomEnabled = st.offlineRoomEnabled,
            offlineRoomTransportMode = st.offlineRoomTransportMode.name,
            offlineRoomGuestPermissions = st.offlineRoomGuestPermissions,
            offlineRoomBluetoothOffsetMs = st.offlineRoomBluetoothOffsetMs,
            cloudSyncEnabled = st.cloudSyncEnabled,
            cloudSyncPrivateGroup = st.cloudSyncPrivateGroup,
            cloudSyncDeviceName = st.cloudSyncDeviceName,
            cloudSyncReportPlays = st.cloudSyncReportPlays,
            notificationsEnabled = st.notificationsEnabled,
            notifyNewReleases = st.notifyNewReleases,
            notifyReleasesFavoriteArtistsOnly = st.notifyReleasesFavoriteArtistsOnly,
            notifyConcerts = st.notifyConcerts,
            notifyPodcasts = st.notifyPodcasts,
            notifyRecommendations = st.notifyRecommendations,
            notifyTrackSwitch = st.notifyTrackSwitch,
            notificationsCheckIntervalMinutes = st.notificationsCheckIntervalMinutes,
            devForceNewYearTheme = st.devForceNewYearTheme,
            devForceHasPlus = st.devForceHasPlus,
            devShowPerfOverlay = st.devShowPerfOverlay,
            devDisableProgressiveBlur = st.devDisableProgressiveBlur,
            devFullscreenCoverSpin = st.devFullscreenCoverSpin,
            devFullscreenCoverSpinAttachedControls = st.devFullscreenCoverSpinAttachedControls,
            devNewFullscreenPlayer = st.devNewFullscreenPlayer,
            devSyncRelayUrl = st.devSyncRelayUrl,
            devSyncRelayApiKey = st.devSyncRelayApiKey,
            fullscreenV2PromoDismissed = st.fullscreenV2PromoDismissed,
            fullscreenV2StageStyle = st.fullscreenV2Settings.stageStyle.storageKey,
            fullscreenV2LyricsFullscreen = st.fullscreenV2Settings.lyricsFullscreen,
            fullscreenV2AutoHideHud = st.fullscreenV2Settings.autoHideHud,
            fullscreenV2HideControlsBackdrop = true,
            fullscreenV2ControlsProgressiveBlur = false,
            fullscreenV2PlayerScalePercent = V2_PLAYER_SCALE_DEFAULT_PERCENT,
        )
    }

    internal fun persistSettingsNow(synchronous: Boolean = false) {
        val storage = settingsStorage ?: return
        val snap = currentPersistedSettings()
        if (synchronous || isImmediatePersistenceScope) {
            storage.save(snap)
        } else {
            settingsSaveJob?.cancel()
            settingsSaveJob = scope.launch(ioDispatcher) {
                settingsWriteMutex.withLock {
                    storage.save(snap)
                }
            }
        }
    }

    fun completeOnboarding() {
        if (!_state.value.showOnboarding) return
        _state.update { it.copy(showOnboarding = false) }
        persistSettingsNow()
    }

    internal fun persistSettingsDebounced() {
        val storage = settingsStorage ?: return
        settingsSaveJob?.cancel()
        settingsSaveJob = scope.launch {
            delay(200L)
            val snap = currentPersistedSettings()
            withContext(ioDispatcher) {
                settingsWriteMutex.withLock {
                    storage.save(snap)
                }
            }
        }
    }

    private data class BootstrapOfflineSnapshot(
        val entries: List<OfflineTrackMeta>,
        val collections: OfflineCollectionsIndex,
        val persistedPending: List<OfflinePendingTrack>,
        val downloadedPendingIds: Set<String>,
    )

    fun bootstrap() {
        if (released) return
        val uid = _state.value.uid
        val retryableCandidateIds = retryableFailedRequests.values.map { it.track.id }
        scope.launch {
            val offlineSnapshot = withContext(ioDispatcher) {
                OfflineMusicStore.bindLegacy(uid)
                OfflineCollectionsStore.bindLegacy(uid)
                val entries = OfflineMusicStore.loadIndex(uid)
                val allCollections = OfflineCollectionsStore.load()
                val collections = allCollections.copy(
                    playlists = allCollections.playlists.filter { it.accountUid == uid },
                    albums = allCollections.albums.filter { it.accountUid == uid },
                    artists = allCollections.artists.filter { it.accountUid == uid },
                )
                val candidateIds = buildSet {
                    for (t in allCollections.pendingTracks) {
                        if (t.id.isNotBlank()) add(t.id)
                    }
                    for (id in retryableCandidateIds) {
                        if (id.isNotBlank()) add(id)
                    }
                }
                val downloadedPendingIds = if (uid.isBlank() || candidateIds.isEmpty()) {
                    emptySet()
                } else {
                    candidateIds.filterTo(HashSet()) { OfflineMusicStore.isDownloaded(it, uid) }
                }
                BootstrapOfflineSnapshot(
                    entries = entries,
                    collections = collections,
                    persistedPending = allCollections.pendingTracks,
                    downloadedPendingIds = downloadedPendingIds,
                )
            }
            if (released) return@launch
            applyOfflineDownloads(offlineSnapshot.entries, offlineSnapshot.collections)
            if (_state.value.player.sourceTarget.trim() == "offline") {
                scheduleRestoredQueueExpansionIfNeeded()
            }
            resumePendingOfflineDownloads(
                persisted = offlineSnapshot.persistedPending,
                downloadedIds = offlineSnapshot.downloadedPendingIds,
            )
        }
        offlineReserve?.start()
        val restoreReactionGeneration = reactionEditGeneration
        scope.launch {
            offlineReactions?.snapshot()?.let { snapshot ->
                if (restoreReactionGeneration == reactionEditGeneration) {
                    _state.update { it.copy(likedTrackIds = snapshot.likedIds, dislikedTrackIds = snapshot.dislikedIds, dislikedArtistIds = snapshot.dislikedArtistIds) }
                }
                val savedPlaylists = if (_state.value.downloadedTrackMetas.isEmpty()) {
                    null
                } else {
                    withContext(ioDispatcher) { OfflineCollectionsStore.load(uid).playlists }
                }
                if (savedPlaylists != null) {
                    rebuildDownloadedPlaylistsForLikes(savedPlaylists)
                }
            }
        }
        if (_state.value.offlineMode || !_state.value.networkAvailable) {
            _state.update { it.copy(wave = it.wave.copy(loading = false, settingsLoading = false, error = null)) }
            return
        }
        scope.launch {
            api.about().onSuccess { (name, avatar) ->
                _state.update {
                    it.copy(
                        accountName = name.ifEmpty { it.accountName },
                        avatarUrl = avatar ?: it.avatarUrl,
                    )
                }
            }
        }
        scope.launch {
            api.pins().onSuccess { pins ->
                _state.update { it.copy(pins = pins) }
            }
        }
        if (uid.isNotEmpty()) {
            scope.launch {
                val (likes, dislikes) = coroutineScope {
                    val liked = async { api.likedIds(uid).getOrNull()?.toSet() }
                    val disliked = async { api.dislikedIds(uid).getOrNull()?.toSet() }
                    liked.await() to disliked.await()
                }
                val mergeGeneration = reactionEditGeneration
                val merged = offlineReactions?.merge(likes, dislikes)
                if (mergeGeneration == reactionEditGeneration) _state.update { st -> st.copy(
                    likedTrackIds = merged?.likedIds ?: likes ?: st.likedTrackIds,
                    dislikedTrackIds = merged?.dislikedIds ?: dislikes ?: st.dislikedTrackIds,
                ) }
                val savedPlaylists = if (_state.value.downloadedTrackMetas.isEmpty()) {
                    null
                } else {
                    withContext(ioDispatcher) { OfflineCollectionsStore.load(uid).playlists }
                }
                if (savedPlaylists != null) {
                    rebuildDownloadedPlaylistsForLikes(savedPlaylists)
                }
                offlineReserve?.offerLikes(_state.value.likedTrackIds)
                offlineReactions?.sync(api)
            }
            scope.launch {
                api.likesCover(uid)?.let { cover ->
                    _state.update { it.copy(likesCover = cover) }
                }
            }
            scope.launch {
                api.likedAlbumIds(uid).onSuccess { ids ->
                    _state.update { it.copy(likedAlbumIds = ids.toSet()) }
                }
            }
            scope.launch {
                api.likedPlaylistKeys(uid).onSuccess { keys ->
                    _state.update { it.copy(likedPlaylistKeys = keys.toSet()) }
                }
            }
            scope.launch {
                api.likedArtists(uid).onSuccess { artists ->
                    _state.update { it.copy(likedArtistIds = artists.mapTo(mutableSetOf()) { a -> a.id }) }
                }
            }
            scope.launch {
                api.dislikedArtists(uid).onSuccess { artists ->
                    val ids = artists.mapTo(mutableSetOf()) { a -> a.id }
                    offlineReactions?.merge(serverDislikedArtistIds = ids)
                    _state.update { it.copy(dislikedArtistIds = ids) }
                }
            }
            refreshUserPlaylists()
        }
        waveController.loadWave(silent = _state.value.wave.wheel.isNotEmpty(), force = true)
        _state.value.player.currentTrack?.let { loadTrackMetadata(it) }
        scheduleRestoredQueueExpansionIfNeeded()
        restoreLastPlayedFromServer()
    }

    private fun restoreLastPlayedFromServer() {
        if (_state.value.offlineMode || _state.value.wave.playbackMode == WavePlaybackMode.Offline) return
        if (enableCloudSync && _state.value.cloudSyncEnabled && ynisonFetcher == null) return
        val restoreWaveGeneration = waveGeneration
        fun mayRestore() = playbackGeneration == 0L && waveGeneration == restoreWaveGeneration &&
            !_state.value.player.isPlaying && _state.value.wave.playbackMode != WavePlaybackMode.Offline
        scope.launch {
            var restoredFromYnison = false
            val ynison = if (ynisonFetcher != null) {
                runCatching { ynisonFetcher.invoke() }.getOrNull()
            } else {
                val token = api.token
                if (token.isNotBlank()) {
                    YnisonApi(api.client, protectionGuard = api.protectionGuard).playing(token, api.deviceId()).getOrNull()
                } else {
                    null
                }
            }
            val hasLocalTrack = _state.value.player.currentTrack != null
            val ynisonIsNewer =
                !hasLocalTrack || (ynison != null && ynison.timestampMs > 0L && ynison.timestampMs > lastPlayedAtMs)
            if (ynison != null && ynisonIsNewer && ynison.trackIds.isNotEmpty() && ynison.index in ynison.trackIds.indices) {
                val windowStart = (ynison.index - 10).coerceAtLeast(0)
                val windowEnd = (windowStart + 40).coerceAtMost(ynison.trackIds.size)
                val windowIds = ynison.trackIds.subList(windowStart, windowEnd)
                val targetId = ynison.trackIds[ynison.index]
                val fetched = api.tracks(windowIds).getOrNull().orEmpty()
                if (fetched.isNotEmpty() && mayRestore()) {
                    val idx = fetched.indexOfFirst { it.id == targetId }.takeIf { it >= 0 } ?: 0
                    val current = fetched[idx]
                    val durSec = current.durationMs / 1000f
                    val posSec = if (durSec > 0f) {
                        (ynison.progressMs / 1000f).coerceIn(0f, durSec)
                    } else {
                        0f
                    }
                    if (ynison.timestampMs > 0L) {
                        lastPlayedAtMs = ynison.timestampMs
                    }
                    val entityType = ynison.entityType.uppercase()
                    val entityId = ynison.entityId.trim()
                    var restoredIsWave = false
                    var restoredStation = ""
                    var restoredSourceHeader = ""
                    var restoredSourceTitle = ""
                    var restoredSourceTarget = ""
                    when {
                        entityType == "RADIO" || entityId.startsWith("user:") || entityId.startsWith("mood:") || entityId.startsWith(
                            "activity:"
                        ) || entityId.startsWith("genre:") -> {
                            restoredIsWave = true
                            restoredStation = entityId.ifBlank { WAVE }
                            restoredSourceHeader = strings.myWave
                            val wheelMatch = _state.value.wave.wheel.firstOrNull { item ->
                                restoredStation in item.seeds || item.station() == restoredStation
                            }
                            restoredSourceTitle = wheelMatch?.name?.ifBlank { null } ?: strings.myWave
                            restoredSourceTarget = "station:$restoredStation"
                        }

                        entityType == "ALBUM" && entityId.isNotBlank() -> {
                            restoredSourceHeader = strings.album
                            restoredSourceTarget = ApiTarget.album(entityId)
                            restoredSourceTitle = current.albumTitle.ifBlank {
                                api.album(entityId).getOrNull()?.first?.title.orEmpty()
                            }
                        }

                        entityType == "PLAYLIST" && entityId.isNotBlank() -> {
                            restoredSourceHeader = strings.playlist
                            val parts = entityId.split(':')
                            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                                restoredSourceTarget = ApiTarget.playlist(parts[0], parts[1])
                                restoredSourceTitle = if (parts[1] == "3" && parts[0] == _state.value.uid) {
                                    strings.likesTitle
                                } else {
                                    api.playlist(parts[0], parts[1]).getOrNull()?.first?.title.orEmpty()
                                }
                            }
                        }

                        entityType == "ARTIST" && entityId.isNotBlank() -> {
                            restoredSourceHeader = strings.artist
                            restoredSourceTarget = ApiTarget.artist(entityId)
                            restoredSourceTitle = current.artists
                        }
                    }
                    if (!mayRestore()) return@launch
                    if (restoredIsWave) {
                        activeWaveStation = restoredStation
                    }
                    _playbackPositionSec.value = posSec
                    updateMediaTimeline(positionSec = posSec, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
                    _state.update { st ->
                        val nextWheelIdx = if (restoredIsWave && st.wave.wheel.isNotEmpty()) {
                            st.wave.wheel.indexOfFirst { item ->
                                restoredStation in item.seeds || item.station() == restoredStation
                            }.takeIf { it >= 0 } ?: st.wave.selectedWheelIndex
                        } else {
                            st.wave.selectedWheelIndex
                        }
                        st.copy(
                            wave = if (restoredIsWave) {
                                st.wave.copy(activeStation = restoredStation, selectedWheelIndex = nextWheelIdx)
                            } else {
                                st.wave
                            },
                            player = st.player.copy(
                                queue = fetched,
                                index = idx,
                                isPlaying = false,
                                positionSec = posSec,
                                sourceTitle = restoredSourceTitle,
                                sourceHeader = restoredSourceHeader,
                                sourceTarget = restoredSourceTarget,
                                isWaveQueue = restoredIsWave,
                                shuffle = if (restoredIsWave) false else st.player.shuffle,
                                formatLabel = "",
                                lyrics = null,
                            ),
                        )
                    }
                    queueSourceGeneration++
                    expandedQueueGeneration = -1L
                    loadTrackMetadata(current)
                    scheduleRestoredQueueExpansionIfNeeded()
                    persistSettingsDebounced()
                    restoredFromYnison = true
                }
            }
            if (!restoredFromYnison && _state.value.player.currentTrack == null && playbackGeneration == 0L) {
                val days = api.history().getOrNull().orEmpty()
                val latestGroup = days.firstOrNull { day -> day.groups.any { it.tracks.isNotEmpty() } }
                    ?.groups
                    ?.firstOrNull { it.tracks.isNotEmpty() }
                val tracks = latestGroup?.tracks.orEmpty()
                if (tracks.isNotEmpty() && _state.value.player.currentTrack == null && mayRestore()) {
                    val current = tracks.first()
                    val isWaveHistory = latestGroup?.kind == com.yawave.app.network.model.HistoryKind.Wave
                    val station = if (isWaveHistory) latestGroup.target.ifBlank { WAVE } else ""

                    val header = when (latestGroup?.kind) {
                        com.yawave.app.network.model.HistoryKind.Wave -> latestGroup.subtitle.ifBlank { strings.myWave }
                        com.yawave.app.network.model.HistoryKind.Album -> strings.album
                        com.yawave.app.network.model.HistoryKind.Playlist -> strings.playlist
                        com.yawave.app.network.model.HistoryKind.Artist -> strings.artist
                        else -> ""
                    }
                    val target = if (isWaveHistory) "station:$station" else latestGroup?.target.orEmpty()
                    if (isWaveHistory) {
                        activeWaveStation = station
                    }
                    _playbackPositionSec.value = 0f
                    updateMediaTimeline(positionSec = 0f, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
                    _state.update { st ->
                        st.copy(
                            wave = if (isWaveHistory) st.wave.copy(activeStation = station) else st.wave,
                            player = st.player.copy(
                                queue = tracks,
                                index = 0,
                                isPlaying = false,
                                positionSec = 0f,
                                sourceTitle = latestGroup?.title.orEmpty(),
                                sourceHeader = header,
                                sourceTarget = target,
                                isWaveQueue = isWaveHistory,
                                shuffle = if (isWaveHistory) false else st.player.shuffle,
                                formatLabel = "",
                                lyrics = null,
                            ),
                        )
                    }
                    queueSourceGeneration++
                    expandedQueueGeneration = -1L
                    loadTrackMetadata(current)
                    scheduleRestoredQueueExpansionIfNeeded()
                    persistSettingsDebounced()
                }
            }
        }
    }

    internal fun refreshUserPlaylists() {
        val uid = _state.value.uid
        if (uid.isEmpty()) return
        scope.launch {
            api.playlists(uid).onSuccess { list ->
                val own = list.filter { it.kind != "3" }
                _state.update { it.copy(userPlaylists = own) }
            }
        }
    }

    // ---------- Navigation ----------

    fun navigate(route: AppRoute) {
        val prev = router.current
        val next = router.navigate(route)
        val direction = if (isTopLevelNavRoute(next) && isTopLevelNavRoute(prev)) {
            NavDirection.Tab
        } else {
            NavDirection.Forward
        }
        applyRoute(next, direction)
    }

    private fun isTopLevelNavRoute(route: AppRoute): Boolean = when (route) {
        AppRoute.Wave,
        AppRoute.Search,
        AppRoute.Trends,
        AppRoute.Concerts,
        AppRoute.NonMusic,
        AppRoute.Collection,
            -> true

        else -> false
    }

    fun openPin(pin: Pin) {
        val t = pin.target.trim()
        if (t.startsWith("station:") || t.startsWith("wave:")) {
            val raw = t.removePrefix("station:").removePrefix("wave:")
            val seeds = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            navigate(AppRoute.Wave)
            if (seeds.isNotEmpty()) {
                playWave(
                    seedOverride = seeds,
                    titleOverride = pin.title.ifBlank { null },
                    headerOverride = pin.subtitle.ifBlank { strings.myWave },
                )
            }
            return
        }
        openTarget(t, pin.title)
    }

    fun openVibeRoom(room: VibeRoom) {
        navigate(AppRoute.Wave)
        playWave(
            seedOverride = room.seeds,
            titleOverride = room.name.ifBlank { strings.myWaveForTwo },
            headerOverride = strings.myWaveForTwo,
        )
    }

    fun createVibeRoom() {
        scope.launch {
            api.createVibeRoom().onSuccess { id ->
                showToast(strings.waveForTwoInvite(id))
                loadCollection()
            }.onFailure { err ->
                showToast(err.message ?: strings.waveForTwoCreateFailed)
            }
        }
    }

    fun openTarget(target: String, title: String = "") {
        val t = target.trim()
        if (t.isEmpty()) return
        if (t.startsWith("${SyncInvitePayload.URI_SCHEME}://", ignoreCase = true)) {
            handleSyncInviteLink(t)
            return
        }
        if (
            t.startsWith("url:") ||
            t.startsWith("http://", ignoreCase = true) ||
            t.startsWith("https://", ignoreCase = true) ||
            t.startsWith("yandexmusic://", ignoreCase = true) ||
            t.startsWith("music.yandex.", ignoreCase = true) ||
            t.startsWith("www.music.yandex.", ignoreCase = true) ||
            t.startsWith("m.music.yandex.", ignoreCase = true)
        ) {
            val rawUrl = t.removePrefix("url:").trim()
            if (rawUrl.isEmpty()) return
            val mapped = LandingParser.webTarget(rawUrl)
            if (mapped.isNotEmpty() && !mapped.startsWith("url:") && mapped != t) {
                openTarget(mapped, title)
                return
            }
            val opened = runCatching { urlOpener(rawUrl) }.getOrDefault(false)
            showToast(if (opened) strings.openedInBrowser else strings.openPageFailed)
            return
        }
        if (t.startsWith("post:")) {
            val id = t.removePrefix("post:").trim()
            if (id.isNotEmpty()) {
                val opened = runCatching { urlOpener("https://music.yandex.ru/post/$id") }.getOrDefault(false)
                showToast(if (opened) strings.openedInBrowser else strings.openPageFailed)
            }
            return
        }
        if (t.startsWith("concert:")) {
            val id = t.removePrefix("concert:").trim()
            if (id.isNotEmpty()) {
                val opened = runCatching { urlOpener("https://music.yandex.ru/concert/$id") }.getOrDefault(false)
                showToast(if (opened) strings.openedInBrowser else strings.openPageFailed)
            }
            return
        }
        if (t.startsWith("clip:")) {
            val id = t.removePrefix("clip:").trim()
            if (id.isNotEmpty()) {
                val opened = runCatching { urlOpener("https://music.yandex.ru/video?ids=$id") }.getOrDefault(false)
                showToast(if (opened) strings.openedInBrowser else strings.openPageFailed)
            }
            return
        }
        if (t.startsWith("track:")) {
            val id = t.removePrefix("track:").substringBefore(':')
            if (id.isNotEmpty()) {
                val pauseGeneration = playbackPauseGeneration
                scope.launch {
                    api.tracks(listOf(id)).onSuccess { list ->
                        if (pauseGeneration != playbackPauseGeneration) return@onSuccess
                        if (list.isNotEmpty()) {
                            playQueue(list, 0, title.ifBlank { list.first().title })
                        }
                    }
                }
            }
            return
        }
        if (t.startsWith("wave:") || t.startsWith("station:")) {
            val raw = t.removePrefix("wave:").removePrefix("station:")
            val seeds = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            navigate(AppRoute.Wave)
            if (seeds.isNotEmpty()) {
                playWave(
                    seedOverride = seeds,
                    titleOverride = title.ifBlank { null },
                    headerOverride = strings.myWave,
                )
            }
            return
        }
        navigate(AppRouter.routeForTarget(t, title))
    }

    fun playTarget(target: String, title: String = "") {
        val t = target.trim()
        val pauseGeneration = playbackPauseGeneration
        when {
            isLikesTarget(t) -> {
                val uid = _state.value.uid
                if (uid.isEmpty()) return
                scope.launch {
                    api.likedTracks(uid).onSuccess { tracks ->
                        if (pauseGeneration != playbackPauseGeneration) return@onSuccess
                        if (tracks.isNotEmpty()) {
                            playQueue(
                                tracks = tracks,
                                startIndex = 0,
                                sourceTitle = title.ifBlank { strings.likesTitle },
                                sourceHeader = strings.playlist,
                                sourceTarget = "likes",
                            )
                        } else {
                            showToast(strings.playlistEmpty)
                        }
                    }.onFailure { err ->
                        showToast(err.message ?: strings.tracksLoadFailed)
                    }
                }
            }

            t.startsWith("playlist:") -> {
                val parts = t.removePrefix("playlist:").split(':')
                if (parts.size != 2) {
                    openTarget(t, title)
                    return
                }
                scope.launch {
                    api.playlist(parts[0], parts[1]).onSuccess { (pl, tracks) ->
                        if (pauseGeneration != playbackPauseGeneration) return@onSuccess
                        if (tracks.isNotEmpty()) {
                            playQueue(
                                tracks = tracks,
                                startIndex = 0,
                                sourceTitle = title.ifBlank { pl.title },
                                sourceHeader = strings.playlist,
                                sourceTarget = t,
                            )
                        } else {
                            showToast(strings.playlistEmpty)
                        }
                    }.onFailure { err ->
                        showToast(err.message ?: strings.playlistLoadFailed)
                    }
                }
            }

            t == "offline" -> {
                refreshOfflineDownloads()
                val tracks = _state.value.downloadedTracks
                if (tracks.isNotEmpty()) {
                    playQueue(
                        tracks = tracks,
                        startIndex = 0,
                        sourceTitle = title.ifBlank { strings.offlineDownloads },
                        sourceHeader = strings.offlineDownloads,
                        sourceTarget = "offline",
                    )
                } else {
                    showToast(strings.offlineEmpty)
                }
            }

            t.startsWith("playlist-uuid:") -> {
                val uuid = t.removePrefix("playlist-uuid:").trim()
                if (uuid.isEmpty()) {
                    openTarget(t, title)
                    return
                }
                scope.launch {
                    api.playlistByUuid(uuid).onSuccess { (pl, tracks) ->
                        if (pauseGeneration != playbackPauseGeneration) return@onSuccess
                        if (tracks.isNotEmpty()) {
                            playQueue(
                                tracks = tracks,
                                startIndex = 0,
                                sourceTitle = title.ifBlank { pl.title },
                                sourceHeader = strings.playlist,
                                sourceTarget = if (pl.uid.isNotBlank() && pl.kind.isNotBlank()) ApiTarget.playlist(
                                    pl.uid,
                                    pl.kind
                                ) else t,
                            )
                        } else {
                            showToast(strings.playlistEmpty)
                        }
                    }.onFailure { err ->
                        showToast(err.message ?: strings.playlistLoadFailed)
                    }
                }
            }

            t.startsWith("album:") -> {
                val id = t.removePrefix("album:")
                scope.launch {
                    api.album(id).onSuccess { (alb, tracks) ->
                        if (pauseGeneration != playbackPauseGeneration) return@onSuccess
                        if (tracks.isNotEmpty()) {
                            playQueue(
                                tracks = tracks,
                                startIndex = 0,
                                sourceTitle = title.ifBlank { alb.title },
                                sourceHeader = strings.album,
                                sourceTarget = t,
                            )
                        } else {
                            showToast(strings.albumEmpty)
                        }
                    }.onFailure { err ->
                        showToast(err.message ?: strings.albumLoadFailed)
                    }
                }
            }

            else -> openTarget(t, title)
        }
    }

    fun startPlaylistWave(target: String, title: String = "") {
        val seed = ApiTarget.playlistWaveSeed(target)
        navigate(AppRoute.Wave)
        playWave(
            seedOverride = listOf(seed),
            titleOverride = title.ifBlank { null },
            headerOverride = strings.myWave,
        )
    }

    fun openGrid(title: String, cards: List<Card>, target: String = "") {
        navigate(AppRoute.Grid(title = title, cards = cards, target = target))
    }

    fun openCollectionSection(block: String, title: String) {
        navigate(AppRoute.CollectionSection(block = block, title = title))
    }

    fun selectCollectionSectionTab(index: Int) {
        _state.update { st ->
            val updated = st.collectionSection.copy(selectedTab = index)
            val nextCached = if (updated.block.isNotBlank()) {
                st.cachedCollectionSections.putBounded(updated.block, updated)
            } else {
                st.cachedCollectionSections
            }
            st.copy(collectionSection = updated, cachedCollectionSections = nextCached)
        }
    }

    fun back() {
        val prev = router.current
        if (prev == AppRoute.Search && _state.value.search.query.isNotEmpty()) {
            pagesController.updateSearchQuery("")
            return
        }
        router.back()?.let { next ->
            if (next == AppRoute.Search && _state.value.search.query.isNotEmpty()) {
                pagesController.updateSearchQuery("")
            }
            applyRoute(next, NavDirection.Back)
        }
    }

    fun backInstant() {
        router.back()?.let { next ->
            if (next == AppRoute.Search && _state.value.search.query.isNotEmpty()) {
                pagesController.updateSearchQuery("")
            }
            applyRoute(next, NavDirection.Back, skipAnimation = true)
        }
    }

    fun forward() {
        router.forward()?.let { applyRoute(it, NavDirection.Forward) }
    }

    fun drainEvictedRouteEntryIds(): List<Long> = router.drainDroppedEntryIds()

    private fun applyRoute(
        route: AppRoute,
        direction: NavDirection = NavDirection.Tab,
        skipAnimation: Boolean = false,
    ) {
        if (_state.value.trailerSheet.open) {
            closeTrailerSheet()
        }
        _state.update {
            it.copy(
                route = route,
                routeEntryId = router.currentEntryId,
                previousRoute = router.previousRoute,
                previousRouteEntryId = router.previousEntryId,
                navDirection = direction,
                skipNextRouteAnimation = skipAnimation,
                canBack = router.canBack,
                canForward = router.canForward,
                activeModal = null,
                player = if (it.player.fullscreenOpen) {
                    it.player.copy(fullscreenOpen = false, sidePanel = PlayerSidePanel.None)
                } else {
                    it.player
                },
            )
        }
        when (route) {
            AppRoute.Wave -> waveController.onWaveRouteEntered()
            AppRoute.Search -> if (_state.value.search.landing == null) loadSearchLanding()
            AppRoute.Trends -> loadLanding("main")
            AppRoute.Concerts -> loadLanding("concerts")
            AppRoute.NonMusic -> loadLanding("non_music")
            AppRoute.Collection -> if (_state.value.collection.data == null) loadCollection()
            is AppRoute.CollectionSection -> loadCollectionSection(route.block, route.title)
            is AppRoute.ListPage -> loadListPage(route.target, route.title)
            is AppRoute.Artist -> loadArtist(route.id)
            is AppRoute.ArtistFamiliar -> loadArtistFamiliar(route.artistId, route.artistName)
            AppRoute.Artists -> {
                if (_state.value.collection.data == null && !_state.value.collection.loading) {
                    loadCollection()
                }
                loadMyArtists()
            }

            AppRoute.Chart -> loadChart()
            AppRoute.History -> loadHistory()
            is AppRoute.Landing -> loadLanding(route.skeletonId)
            is AppRoute.Offline -> refreshOfflineDownloads()
            AppRoute.Settings, is AppRoute.SettingsDetail, is AppRoute.Grid, AppRoute.SyncRoom -> Unit
        }
    }

    // ---------- UI Preferences & Modals ----------

    // ---------- UI Preferences & Modals (delegated to SettingsController) ----------

    fun toggleSidebar() = settingsController.toggleSidebar()
    fun setOfflineMode(enabled: Boolean) {
        val before = _state.value
        val playerState = before.player
        val trackToReload = playerState.currentTrack.takeIf { enabled && !before.offlineMode }
        settingsController.setOfflineMode(enabled)
        val after = _state.value
        if (after.offlineMode || !after.networkAvailable) offlineReserve?.pause() else offlineReserve?.resume()
        checkCurrentTrackSlopless()
        if (trackToReload != null) {
            startTrackPlayback(trackToReload, startPositionSec = _playbackPositionSec.value)
        }
        if (before.offlineMode && !after.offlineMode && after.networkAvailable) {
            resumePendingOfflineDownloads()
            onConnectivityRestored()
        }
    }

    internal fun setManualOfflineMode(enabled: Boolean) {
        val current = _state.value
        val targetOffline = enabled
        val targetPromptDismissed = if (enabled) false else current.offlinePromptDismissed
        if (current.manualOfflineMode == enabled &&
            current.offlineMode == targetOffline &&
            !current.autoOfflineMode &&
            current.offlinePromptDismissed == targetPromptDismissed
        ) {
            return
        }
        _state.update {
            it.copy(
                manualOfflineMode = enabled,
                autoOfflineMode = false,
                offlineMode = targetOffline,
                offlinePromptDismissed = targetPromptDismissed,
            )
        }
        api.offlineMode = targetOffline
        val updated = _state.value
        syncRoomController.notifyLocalConnectivityChanged(
            offlineMode = updated.offlineMode,
            networkAvailable = updated.networkAvailable,
        )
        cloudSyncController.onNetworkOrOfflineChanged()
        clearPreloadedNext()
        persistSettingsNow()
        com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
    }

    fun acceptOfflineModeSuggestion() {
        val current = _state.value
        if (current.offlineMode) return
        _state.update {
            it.copy(
                autoOfflineMode = true,
                offlineMode = true,
                offlinePromptDismissed = false,
            )
        }
        api.offlineMode = true
        val afterOfflineUpdate = _state.value
        syncRoomController.notifyLocalConnectivityChanged(
            offlineMode = afterOfflineUpdate.offlineMode,
            networkAvailable = afterOfflineUpdate.networkAvailable,
        )
        cloudSyncController.onNetworkOrOfflineChanged()
        clearPreloadedNext()
        offlineReserve?.pause()
        com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
        checkCurrentTrackSlopless()
        val updated = _state.value
        val playerState = updated.player
        if (playerState.isWaveQueue) {
            if (!waveController.switchToOfflineForAutoOffline() &&
                playerState.currentTrack != null &&
                playerState.isPlaying
            ) {
                startTrackPlayback(playerState.currentTrack!!, startPositionSec = _playbackPositionSec.value)
            }
        } else if (playerState.currentTrack != null && playerState.isPlaying) {
            startTrackPlayback(playerState.currentTrack!!, startPositionSec = _playbackPositionSec.value)
        }
    }

    fun dismissOfflineModeSuggestion() {
        _state.update { it.copy(offlinePromptDismissed = true) }
    }

    fun updateScreenLocked(locked: Boolean) {
        screenLocked = locked
        val current = _state.value
        if (locked && !current.networkAvailable && !current.offlineMode &&
            current.player.isPlaying && current.player.currentTrack != null
        ) {
            enterAutoOfflineForLockedPlayback()
        }
    }

    fun updateNetworkAvailability(available: Boolean) {
        val current = _state.value
        if (current.networkAvailable == available) return
        if (!available) {
            _state.update { it.copy(networkAvailable = false, offlinePromptDismissed = false) }
            val updated = _state.value
            syncRoomController.notifyLocalConnectivityChanged(
                offlineMode = updated.offlineMode,
                networkAvailable = updated.networkAvailable,
            )
            cloudSyncController.onNetworkOrOfflineChanged()
            offlineReserve?.pause()
            com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
            if (!updated.offlineMode &&
                updated.player.isPlaying &&
                updated.player.currentTrack != null &&
                isEffectivelyScreenLocked()
            ) {
                enterAutoOfflineForLockedPlayback()
            }
            return
        }
        val nextOffline = current.manualOfflineMode
        _state.update {
            it.copy(
                networkAvailable = true,
                autoOfflineMode = false,
                offlineMode = nextOffline,
                offlinePromptDismissed = false,
            )
        }
        api.offlineMode = nextOffline
        val updated = _state.value
        syncRoomController.notifyLocalConnectivityChanged(
            offlineMode = updated.offlineMode,
            networkAvailable = updated.networkAvailable,
        )
        cloudSyncController.onNetworkOrOfflineChanged()
        if (nextOffline != current.offlineMode) {
            clearPreloadedNext()
        }
        com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
        if (!nextOffline) {
            offlineReserve?.resume()
            resumePendingOfflineDownloads()
            onConnectivityRestored()
        }
    }

    private fun enterAutoOfflineForLockedPlayback() {
        if (_state.value.offlineMode) return
        _state.update {
            it.copy(
                autoOfflineMode = true,
                offlineMode = true,
                offlinePromptDismissed = false,
            )
        }
        api.offlineMode = true
        val st = _state.value
        syncRoomController.notifyLocalConnectivityChanged(
            offlineMode = st.offlineMode,
            networkAvailable = st.networkAvailable,
        )
        cloudSyncController.onNetworkOrOfflineChanged()
        clearPreloadedNext()
        offlineReserve?.pause()
        com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
        checkCurrentTrackSlopless()
        val playerState = st.player
        if (playerState.isWaveQueue) {
            waveController.switchToOfflineForAutoOffline()
        } else {
            val track = playerState.currentTrack
            if (track != null && playerState.isPlaying) {
                val isStalled = audioPlayer?.state?.value?.let {
                    it.status == PlaybackStatus.Loading || it.buffering || it.status == PlaybackStatus.Error
                } == true
                if (isStalled) {
                    startTrackPlayback(track, startPositionSec = _playbackPositionSec.value)
                }
            }
        }
    }

    private fun onConnectivityRestored() {
        if (api.protectionGuard.isBlocked(RequestClass.Catalog)) return
        waveController.markWheelDirty()
        bootstrap()
        waveController.reconnect()
        pagesController.refreshCurrentRouteAfterReconnect()
        refreshAccountStatusIfStale()
        if (_state.value.sloplessEnabled) {
            checkCurrentTrackSlopless()
            if (observedSloplessTracks.isNotEmpty()) {
                observeTracksForSlopless(observedSloplessTracks.values.toList())
            }
            if (observedSloplessArtistIds.isNotEmpty()) {
                observeArtistIdsForSlopless(observedSloplessArtistIds.toList())
            }
        }
    }
    fun setAutoWaveDownloads(enabled: Boolean) = settingsController.setAutoWaveDownloads(enabled)
    fun setAutoLikedDownloads(enabled: Boolean) = settingsController.setAutoLikedDownloads(enabled)
    fun setOfflineReserveQuota(bytes: Long) = settingsController.setOfflineReserveQuota(bytes)
    fun toggleTheme() = settingsController.toggleTheme()
    fun setDarkTheme(dark: Boolean) = settingsController.setDarkTheme(dark)
    fun setThemeMode(mode: ThemeMode) = settingsController.setThemeMode(mode)
    fun setCustomAccent(enabled: Boolean) = settingsController.setCustomAccent(enabled)
    fun setWaveAnimationStyle(style: WaveAnimationStyle) = settingsController.setWaveAnimationStyle(style)
    fun setWaveMotion(enabled: Boolean) = settingsController.setWaveMotion(enabled)
    fun setSmoothMotion(enabled: Boolean) = settingsController.setSmoothMotion(enabled)
    fun setHideNavTrends(hidden: Boolean) = settingsController.setHideNavTrends(hidden)
    fun setHideNavConcerts(hidden: Boolean) = settingsController.setHideNavConcerts(hidden)
    fun setHideNavNonMusic(hidden: Boolean) = settingsController.setHideNavNonMusic(hidden)
    fun setNormalizeVolume(enabled: Boolean) = settingsController.setNormalizeVolume(enabled)
    fun setCrossfade(enabled: Boolean) = settingsController.setCrossfade(enabled)
    fun setCrossfadeSecs(secs: Int) = settingsController.setCrossfadeSecs(secs)
    fun setAddToEnd(enabled: Boolean) = settingsController.setAddToEnd(enabled)
    fun setAllowExplicit(enabled: Boolean) = settingsController.setAllowExplicit(enabled)
    fun setLessAi(enabled: Boolean) = settingsController.setLessAi(enabled)
    fun setAutostart(enabled: Boolean) = settingsController.setAutostart(enabled)
    fun setRunInBackground(enabled: Boolean) = settingsController.setRunInBackground(enabled)
    fun setLightMode(enabled: Boolean) = settingsController.setLightMode(enabled)
    fun setAutoLightModeInGameMode(enabled: Boolean) = settingsController.setAutoLightModeInGameMode(enabled)
    fun setDisableAiInLightMode(enabled: Boolean) = settingsController.setDisableAiInLightMode(enabled)
    fun setGameModeActive(active: Boolean) = settingsController.setGameModeActive(active)
    fun setAutoDownloadListened(enabled: Boolean) = settingsController.setAutoDownloadListened(enabled)
    fun setDjMix(enabled: Boolean) = settingsController.setDjMix(enabled)
    fun setDjEngineVersion(version: DjEngineVersion) = settingsController.setDjEngineVersion(version)
    fun setDjV2Mode(mode: DjV2Mode) = settingsController.setDjV2Mode(mode)
    fun applyDjPreset(preset: DjPreset) = settingsController.applyDjPreset(preset)
    fun updateDjSettings(debounced: Boolean = false, transform: (DjMixSettings) -> DjMixSettings) =
        settingsController.updateDjSettings(debounced, transform)
    fun resetDjSettings() = settingsController.resetDjSettings()
    fun setTrackColorAccent(enabled: Boolean) = settingsController.setTrackColorAccent(enabled)
    fun setAccentColorHex(hex: String) = settingsController.setAccentColorHex(hex)
    fun setAppIcon(variant: AppIconVariant) = settingsController.setAppIcon(variant)
    fun setNewYearThemeEnabled(enabled: Boolean) = settingsController.setNewYearThemeEnabled(enabled)
    fun refreshSeasonalTheme(isNewYearSeason: Boolean = isNewYearSeasonNow()) =
        settingsController.refreshSeasonalTheme(isNewYearSeason)
    fun setPlayerBlurredBg(enabled: Boolean) = settingsController.setPlayerBlurredBg(enabled)
    fun setPlayerBeatPulse(enabled: Boolean) = settingsController.setPlayerBeatPulse(enabled)
    fun setPlayerCoverShake(enabled: Boolean) = settingsController.setPlayerCoverShake(enabled)
    fun setPlayerPulseSharpness(value: Int) = settingsController.setPlayerPulseSharpness(value)
    fun setMixTransitionAnimation(enabled: Boolean) = settingsController.setMixTransitionAnimation(enabled)
    fun setCoverTransitionStyle(style: CoverTransitionStyle) = settingsController.setCoverTransitionStyle(style)
    fun setWaveLiveAura(enabled: Boolean) = settingsController.setWaveLiveAura(enabled)
    fun setWaveAuraPulse(enabled: Boolean) = settingsController.setWaveAuraPulse(enabled)
    fun setWaveVideoClips(enabled: Boolean) = settingsController.setWaveVideoClips(enabled)
    fun setPlayerVideoClips(enabled: Boolean) = settingsController.setPlayerVideoClips(enabled)
    fun setDevForceNewYearTheme(value: Boolean?) = settingsController.setDevForceNewYearTheme(value)
    fun setDevForceHasPlus(override: Boolean?) = settingsController.setDevForceHasPlus(override)
    fun setDevShowPerfOverlay(enabled: Boolean) = settingsController.setDevShowPerfOverlay(enabled)
    fun setDevDisableProgressiveBlur(enabled: Boolean) = settingsController.setDevDisableProgressiveBlur(enabled)
    fun setDevFullscreenCoverSpin(enabled: Boolean) = settingsController.setDevFullscreenCoverSpin(enabled)
    fun setDevFullscreenCoverSpinAttachedControls(enabled: Boolean) = settingsController.setDevFullscreenCoverSpinAttachedControls(enabled)
    fun setDevNewFullscreenPlayer(enabled: Boolean) = settingsController.setDevNewFullscreenPlayer(enabled)
    fun setDevSyncRelayUrl(url: String) = settingsController.setDevSyncRelayUrl(url)
    fun setDevSyncRelayApiKey(key: String) = settingsController.setDevSyncRelayApiKey(key)
    fun setFullscreenV2PromoDismissed(dismissed: Boolean) = settingsController.setFullscreenV2PromoDismissed(dismissed)
    fun setFullscreenV2StageStyle(style: FullscreenV2StageStyle) = settingsController.setFullscreenV2StageStyle(style)
    fun setFullscreenV2LyricsFullscreen(enabled: Boolean) = settingsController.setFullscreenV2LyricsFullscreen(enabled)
    fun setFullscreenV2AutoHideHud(enabled: Boolean) = settingsController.setFullscreenV2AutoHideHud(enabled)
    fun setAutoSyncLyrics(enabled: Boolean) = settingsController.setAutoSyncLyrics(enabled)
    fun setDjAiAnalysisEnabled(enabled: Boolean) = settingsController.setDjAiAnalysisEnabled(enabled)
    fun setKaraokeDefaultVocalLevel(level: Float) = settingsController.setKaraokeDefaultVocalLevel(level)

    fun downloadAiModel(id: AiModelId) {
        AiModelManager.startDownload(id) { ok ->
            if (ok) {
                scope.launch {
                    if (_state.value.storageBreakdown.scanned) {
                        refreshStorageBreakdown()
                    }
                }
            }
        }
    }

    fun cancelAiModelDownload(id: AiModelId) {
        AiModelManager.cancelDownload(id)
    }

    fun deleteAiModel(id: AiModelId) {
        when (id) {
            AiModelId.LyricsSync -> {
                lyricsAlignJob?.cancel()
                lyricsAlignJob = null
                lyricsAlignTrackId = null
                scope.launch {
                    AiModelManager.deleteModel(id)
                    _state.update { st ->
                        st.copy(
                            autoSyncLyrics = false,
                            player = st.player.copy(
                                lyricsAligning = false,
                                lyricsAlignProgress = 0f,
                                lyricsAlignError = null,
                            ),
                        )
                    }
                    persistSettingsNow()
                    refreshStorageBreakdown()
                }
            }
            AiModelId.DjMixAi -> {
                AiDjTrackAnalyzer.releaseSessions()
                scope.launch {
                    AiModelManager.deleteModel(id)
                    refreshStorageBreakdown()
                }
            }
            AiModelId.Karaoke -> {
                karaokeSeparateJob?.cancel()
                karaokeSeparateJob = null
                karaokeSeparateTrackId = null
                KaraokeStemSeparator.releaseSessions()
                audioPlayer?.setKaraokeStem(null, 1f)
                scope.launch {
                    AiModelManager.deleteModel(id)
                    _state.update { st ->
                        st.copy(
                            karaokeActive = false,
                            karaokeVocalLevel = 1f,
                            karaokeSeparating = false,
                            karaokeProgress = 0f,
                            karaokeError = null,
                            karaokeReadyTrackId = null,
                        )
                    }
                    persistSettingsNow()
                    refreshStorageBreakdown()
                }
            }
        }
    }

    internal fun deleteAllAiModels(onDone: (() -> Unit)? = null) {
        lyricsAlignJob?.cancel()
        lyricsAlignJob = null
        lyricsAlignTrackId = null
        karaokeSeparateJob?.cancel()
        karaokeSeparateJob = null
        karaokeSeparateTrackId = null
        AiDjTrackAnalyzer.releaseSessions()
        KaraokeStemSeparator.releaseSessions()
        audioPlayer?.setKaraokeStem(null, 1f)
        scope.launch {
            for (id in AiModelId.entries) {
                runSuspendCatching { AiModelManager.deleteModel(id) }
            }
            runSuspendCatching { clearPlatformAiModelFiles() }
            _state.update { st ->
                st.copy(
                    autoSyncLyrics = false,
                    karaokeActive = false,
                    karaokeVocalLevel = 1f,
                    karaokeSeparating = false,
                    karaokeProgress = 0f,
                    karaokeError = null,
                    karaokeReadyTrackId = null,
                    player = st.player.copy(
                        lyricsAligning = false,
                        lyricsAlignProgress = 0f,
                        lyricsAlignError = null,
                    ),
                )
            }
            persistSettingsNow()
            AiModelManager.refreshAll()
            refreshStorageBreakdown()
            onDone?.invoke()
        }
    }

    fun clearAiCache() {
        scope.launch {
            withContext(ioDispatcher) {
                AiModelManager.clearAllAiCaches()
            }
            _state.update { st ->
                st.copy(
                    karaokeReadyTrackId = if (st.karaokeActive) st.karaokeReadyTrackId else null,
                )
            }
            refreshStorageBreakdown()
        }
    }

    fun clearKaraokeCache() {
        scope.launch {
            withContext(ioDispatcher) {
                AiModelManager.clearCacheSubdir(KaraokeStemSeparator.CACHE_SUBDIR)
            }
            _state.update { st ->
                st.copy(
                    karaokeReadyTrackId = if (st.karaokeActive) st.karaokeReadyTrackId else null,
                )
            }
            refreshStorageBreakdown()
        }
    }

    fun openAiSettings() {
        setFullscreen(false)
        navigate(AppRoute.SettingsDetail(SettingsSection.Ai))
    }

    fun toggleKaraoke() {
        setKaraokeEnabled(!_state.value.karaokeActive)
    }

    fun setKaraokeEnabled(enabled: Boolean) {
        val st = _state.value
        if (!enabled) {
            karaokeSeparateJob?.cancel()
            karaokeSeparateJob = null
            karaokeSeparateTrackId = null
            audioPlayer?.setKaraokeStem(null, 1f)
            _state.update {
                it.copy(
                    karaokeActive = false,
                    karaokeSeparating = false,
                    karaokeProgress = 0f,
                    karaokeVocalLevel = 1f,
                    karaokeReadyTrackId = null,
                    karaokeError = null,
                )
            }
            persistSettingsNow()
            return
        }
        val level = st.karaokeDefaultVocalLevel.coerceIn(0f, 1f)
        _state.update {
            it.copy(
                karaokeActive = true,
                karaokeVocalLevel = level,
                karaokeError = null,
            )
        }
        persistSettingsNow()

        if (!KaraokeStemSeparator.isReady()) {
            AiModelManager.startDownload(AiModelId.Karaoke) { ok ->
                if (ok && _state.value.karaokeActive) {
                    scope.launch {
                        maybeApplyKaraokeToCurrentTrack()
                    }
                }
            }
            return
        }
        maybeApplyKaraokeToCurrentTrack()
    }

    private fun maybeApplyKaraokeToCurrentTrack() {
        val st = _state.value
        if (!st.karaokeActive || st.aiDisabledByLightMode) return
        val track = st.player.currentTrack ?: return
        if (!KaraokeStemSeparator.isReady()) {
            AiModelManager.startDownload(AiModelId.Karaoke) { ok ->
                if (ok && _state.value.karaokeActive) {
                    scope.launch {
                        maybeApplyKaraokeToCurrentTrack()
                    }
                }
            }
            return
        }
        val cachedPath = KaraokeStemSeparator.cachedStemPath(track.id)
        if (!cachedPath.isNullOrBlank()) {
            val level = st.karaokeDefaultVocalLevel.coerceIn(0f, 1f)
            audioPlayer?.setKaraokeStem(cachedPath, level)
            _state.update { cur ->
                if (cur.player.currentTrack?.id != track.id || !cur.karaokeActive) cur
                else cur.copy(
                    karaokeVocalLevel = level,
                    karaokeSeparating = false,
                    karaokeProgress = 1f,
                    karaokeReadyTrackId = track.id,
                    karaokeError = null,
                )
            }
            return
        }
        separateCurrentTrackKaraoke()
    }

    fun separateCurrentTrackKaraoke() {
        val st = _state.value
        if (!st.karaokeActive || st.aiDisabledByLightMode) return
        val track = st.player.currentTrack ?: return
        if (!KaraokeStemSeparator.isReady()) return
        val cachedPath = KaraokeStemSeparator.cachedStemPath(track.id)
        if (!cachedPath.isNullOrBlank()) {
            val level = st.karaokeDefaultVocalLevel.coerceIn(0f, 1f)
            audioPlayer?.setKaraokeStem(cachedPath, level)
            _state.update { cur ->
                if (cur.player.currentTrack?.id != track.id || !cur.karaokeActive) cur
                else cur.copy(
                    karaokeActive = true,
                    karaokeVocalLevel = level,
                    karaokeSeparating = false,
                    karaokeProgress = 1f,
                    karaokeError = null,
                    karaokeReadyTrackId = track.id,
                )
            }
            return
        }
        if (karaokeSeparateJob?.isActive == true && karaokeSeparateTrackId == track.id) return

        val initialAudioSource = currentTrackResolvedUrl?.takeIf { it.first == track.id }?.second
            ?: OfflineMusicStore.localFilePath(track.id, st.uid)

        karaokeSeparateJob?.cancel()
        karaokeSeparateTrackId = track.id
        _state.update { cur ->
            if (cur.player.currentTrack?.id != track.id) cur
            else cur.copy(
                karaokeSeparating = true,
                karaokeProgress = 0.02f,
                karaokeError = null,
            )
        }

        karaokeSeparateJob = scope.launch {
            try {
                val audioSource = initialAudioSource ?: resolveSyncOnlineStream(track.id)?.localUrlOrPath
                if (audioSource.isNullOrBlank()) {
                    if (_state.value.player.currentTrack?.id == track.id) {
                        _state.update { cur ->
                            cur.copy(
                                karaokeSeparating = false,
                                karaokeProgress = 0f,
                                karaokeError = "no_audio_source",
                            )
                        }
                    }
                    return@launch
                }
                val stemPath = KaraokeStemSeparator.separateTrack(
                    trackId = track.id,
                    urlOrPath = audioSource,
                    userAgent = api.userAgent(),
                    onProgress = { pct ->
                        _state.update { cur ->
                            if (cur.player.currentTrack?.id != track.id || !cur.karaokeActive) cur
                            else cur.copy(karaokeProgress = pct)
                        }
                    },
                )
                val latest = _state.value
                if (!latest.karaokeActive || latest.aiDisabledByLightMode || latest.player.currentTrack?.id != track.id) return@launch
                if (!stemPath.isNullOrBlank()) {
                    val level = latest.karaokeDefaultVocalLevel.coerceIn(0f, 1f)
                    audioPlayer?.setKaraokeStem(stemPath, level)
                    _state.update { cur ->
                        if (cur.player.currentTrack?.id != track.id || !cur.karaokeActive) cur
                        else cur.copy(
                            karaokeActive = true,
                            karaokeVocalLevel = level,
                            karaokeSeparating = false,
                            karaokeProgress = 1f,
                            karaokeError = null,
                            karaokeReadyTrackId = track.id,
                        )
                    }
                } else {
                    _state.update { cur ->
                        if (cur.player.currentTrack?.id != track.id) cur
                        else cur.copy(
                            karaokeSeparating = false,
                            karaokeProgress = 0f,
                            karaokeError = "failed",
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { cur ->
                        cur.copy(
                            karaokeSeparating = false,
                            karaokeProgress = 0f,
                            karaokeError = "failed",
                        )
                    }
                }
            }
        }
    }

    fun setKaraokeVocalLevel(level: Float) {
        val clamped = if (level.isFinite()) level.coerceIn(0f, 1f) else 0.15f
        val isKaraokeOn = _state.value.karaokeActive
        _state.update { st ->
            st.copy(
                karaokeDefaultVocalLevel = clamped,
                karaokeVocalLevel = if (st.karaokeActive) clamped else st.karaokeVocalLevel,
            )
        }
        if (isKaraokeOn) {
            audioPlayer?.setKaraokeVocalLevel(clamped)
        }
        persistSettingsDebounced()
    }

    fun cancelKaraokeSeparation() {
        setKaraokeEnabled(false)
    }

    fun downloadLyricsSyncModel(syncCurrentAfter: Boolean = false) {
        com.yawave.app.lyrics.LyricsModelManager.startDownload { ok ->
            if (ok && syncCurrentAfter) {
                scope.launch {
                    syncCurrentTrackLyrics(autoDownloadIfMissing = false)
                }
            }
        }
    }

    fun cancelLyricsSyncModelDownload() {
        com.yawave.app.lyrics.LyricsModelManager.cancelDownload()
    }

    fun deleteLyricsSyncModel() {
        lyricsAlignJob?.cancel()
        lyricsAlignJob = null
        lyricsAlignTrackId = null
        scope.launch {
            com.yawave.app.lyrics.LyricsModelManager.deleteModel()
            _state.update { st ->
                st.copy(
                    autoSyncLyrics = false,
                    player = st.player.copy(
                        lyricsAligning = false,
                        lyricsAlignProgress = 0f,
                        lyricsAlignError = null,
                    ),
                )
            }
            persistSettingsNow()
        }
    }

    fun syncCurrentTrackLyrics(autoDownloadIfMissing: Boolean = true) {
        val st = _state.value
        if (st.aiDisabledByLightMode) return
        val track = st.player.currentTrack ?: return
        val lyrics = st.player.lyrics ?: return
        if (lyrics.hasMeaningfulSyncedLyrics()) return
        if (lyrics.text.none { com.yawave.app.network.model.isMeaningfulLyricLine(it) }) return
        if (!com.yawave.app.lyrics.PlatformTinyAsrEngine.isRuntimeSupported) return

        if (!com.yawave.app.lyrics.LyricsModelManager.isModelReady()) {
            if (autoDownloadIfMissing) {
                downloadLyricsSyncModel(syncCurrentAfter = true)
            }
            return
        }

        if (lyricsAlignJob?.isActive == true && lyricsAlignTrackId == track.id) return
        val initialAudioSource = currentTrackResolvedUrl?.takeIf { it.first == track.id }?.second
            ?: OfflineMusicStore.localFilePath(track.id, st.uid)

        lyricsAlignJob?.cancel()
        lyricsAlignTrackId = track.id
        val durSec = (track.durationMs / 1000f).coerceAtLeast(0f)
        _state.update { cur ->
            if (cur.player.currentTrack?.id != track.id) cur
            else cur.copy(
                player = cur.player.copy(
                    lyricsAligning = true,
                    lyricsAlignProgress = 0.02f,
                    lyricsAlignError = null,
                ),
            )
        }

        lyricsAlignJob = scope.launch {
            try {
                val audioSource = initialAudioSource ?: resolveSyncOnlineStream(track.id)?.localUrlOrPath
                if (audioSource.isNullOrBlank()) {
                    if (_state.value.player.currentTrack?.id == track.id) {
                        _state.update { cur ->
                            cur.copy(
                                player = cur.player.copy(
                                    lyricsAligning = false,
                                    lyricsAlignProgress = 0f,
                                    lyricsAlignError = "no_audio_source",
                                ),
                            )
                        }
                    }
                    return@launch
                }
                val aligned = com.yawave.app.lyrics.LyricsAutoAligner.alignTrackLyrics(
                    trackId = track.id,
                    audioUrlOrPath = audioSource,
                    userAgent = api.userAgent(),
                    plainLyrics = lyrics,
                    durationHintSec = durSec,
                    onProgress = { pct ->
                        _state.update { cur ->
                            if (cur.player.currentTrack?.id != track.id) cur
                            else cur.copy(player = cur.player.copy(lyricsAlignProgress = pct))
                        }
                    },
                )
                if (_state.value.player.currentTrack?.id != track.id) return@launch
                if (aligned != null && aligned.hasMeaningfulSyncedLyrics()) {
                    _state.update { cur ->
                        cur.copy(
                            player = cur.player.copy(
                                lyrics = aligned,
                                lyricsAligning = false,
                                lyricsAlignProgress = 1f,
                                lyricsAlignError = null,
                            ),
                        )
                    }
                    val uid = _state.value.uid
                    withContext(ioDispatcher) {
                        if (OfflineMusicStore.isDownloaded(track.id, uid)) {
                            OfflineMusicStore.updateTrackLyrics(
                                trackId = track.id,
                                lyrics = OfflineLyricsData.fromLyrics(aligned),
                                accountUid = uid,
                            )
                        }
                    }
                } else {
                    _state.update { cur ->
                        if (cur.player.currentTrack?.id != track.id) cur
                        else cur.copy(
                            player = cur.player.copy(
                                lyricsAligning = false,
                                lyricsAlignProgress = 0f,
                                lyricsAlignError = "failed",
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { cur ->
                        cur.copy(
                            player = cur.player.copy(
                                lyricsAligning = false,
                                lyricsAlignProgress = 0f,
                                lyricsAlignError = "failed",
                            ),
                        )
                    }
                }
            }
        }
    }

    @kotlin.concurrent.Volatile
    private var appUiVisible: Boolean = true

    fun onAppVisibilityChanged(visible: Boolean) {
        val wasVisible = appUiVisible
        appUiVisible = visible
        if (!visible) {
            if (lyricsAlignJob?.isActive == true) {
                lyricsAlignJob?.cancel()
                lyricsAlignJob = null
                lyricsAlignTrackId = null
                _state.update { st ->
                    if (!st.player.lyricsAligning && st.player.lyricsAlignError == null) st
                    else st.copy(
                        player = st.player.copy(
                            lyricsAligning = false,
                            lyricsAlignProgress = 0f,
                            lyricsAlignError = null,
                        ),
                    )
                }
            }
        } else if (!wasVisible) {
            maybeAutoSyncCurrentTrackLyrics()
        }
    }

    internal fun onAiLightModePolicyChanged() {
        val st = _state.value
        if (st.aiDisabledByLightMode) {
            if (lyricsAlignJob?.isActive == true) {
                lyricsAlignJob?.cancel()
                lyricsAlignJob = null
                lyricsAlignTrackId = null
                _state.update { cur ->
                    cur.copy(
                        player = cur.player.copy(
                            lyricsAligning = false,
                            lyricsAlignProgress = 0f,
                            lyricsAlignError = null,
                        ),
                    )
                }
            }
            karaokeSeparateJob?.cancel()
            karaokeSeparateJob = null
            karaokeSeparateTrackId = null
            audioPlayer?.setKaraokeStem(null, 1f)
            _state.update { cur ->
                if (!cur.karaokeSeparating && cur.karaokeError == null && cur.karaokeReadyTrackId == null) {
                    cur
                } else {
                    cur.copy(
                        karaokeSeparating = false,
                        karaokeProgress = 0f,
                        karaokeError = null,
                        karaokeReadyTrackId = null,
                    )
                }
            }
        } else {
            if (st.karaokeActive) {
                maybeApplyKaraokeToCurrentTrack()
            }
            if (st.autoSyncLyrics) {
                maybeAutoSyncCurrentTrackLyrics()
            }
        }
    }

    internal fun maybeAutoSyncCurrentTrackLyrics() {
        val st = _state.value
        if (!st.autoSyncLyrics) return
        if (st.aiDisabledByLightMode) return
        if (!appUiVisible || !com.yawave.app.audio.BassMeterBus.uiVisible) return
        if (!com.yawave.app.lyrics.LyricsModelManager.isModelReady()) return
        val lyrics = st.player.lyrics ?: return
        if (lyrics.hasMeaningfulSyncedLyrics()) return
        if (lyrics.text.none { com.yawave.app.network.model.isMeaningfulLyricLine(it) }) return
        syncCurrentTrackLyrics(autoDownloadIfMissing = false)
    }
    fun resetNotificationSeenState() = settingsController.resetNotificationSeenState()
    fun reopenOnboarding() = settingsController.reopenOnboarding()
    fun devResetApiProtectionGuard() = settingsController.devResetApiProtectionGuard()
    fun setWaveTrackCover(enabled: Boolean) = settingsController.setWaveTrackCover(enabled)
    fun setWaveFps(fps: Int) = settingsController.setWaveFps(fps)
    fun setSloplessEnabled(enabled: Boolean) = settingsController.setSloplessEnabled(enabled)
    fun setSloplessBlockEnabled(enabled: Boolean) = settingsController.setSloplessBlockEnabled(enabled)
    fun setSloplessHideFromLists(enabled: Boolean) = settingsController.setSloplessHideFromLists(enabled)
    fun setSloplessMode(mode: SloplessMode) = settingsController.setSloplessMode(mode)
    fun setSloplessArtistThreshold(percent: Int) = settingsController.setSloplessArtistThreshold(percent)
    fun setUncensoredTracks(enabled: Boolean) = settingsController.setUncensoredTracks(enabled)
    fun setBypass451(enabled: Boolean) = settingsController.setBypass451(enabled)
    fun setBypass451Mode(mode: Bypass451Mode) = settingsController.setBypass451Mode(mode)
    fun setBypass451CustomUrl(url: String) = settingsController.setBypass451CustomUrl(url)
    fun markBypass451PromptShown() = settingsController.markBypass451PromptShown()
    fun applyStartupBypass451(enabled: Boolean, mode: Bypass451Mode, customUrl: String) =
        settingsController.applyStartupBypass451(enabled, mode, customUrl)
    fun openErrorLogs() = settingsController.openErrorLogs()
    fun setOfflineRoomEnabled(enabled: Boolean) = settingsController.setOfflineRoomEnabled(enabled)
    fun setOfflineRoomTransportMode(mode: OfflineRoomTransportMode) =
        settingsController.setOfflineRoomTransportMode(mode)
    fun setOfflineRoomGuestPermissions(permissions: GuestPlaybackPermissions) =
        settingsController.setOfflineRoomGuestPermissions(permissions)
    fun setOfflineRoomPausePlayPermission(mode: GuestPermissionMode) =
        settingsController.setOfflineRoomPausePlayPermission(mode)
    fun setOfflineRoomSeekPermission(mode: GuestPermissionMode) =
        settingsController.setOfflineRoomSeekPermission(mode)
    fun setOfflineRoomSkipPermission(mode: GuestPermissionMode) =
        settingsController.setOfflineRoomSkipPermission(mode)
    fun setOfflineRoomQueuePermission(mode: GuestPermissionMode) =
        settingsController.setOfflineRoomQueuePermission(mode)
    fun setOfflineRoomBluetoothOffsetMs(offsetMs: Long) =
        settingsController.setOfflineRoomBluetoothOffsetMs(offsetMs)
    fun setCloudSyncEnabled(enabled: Boolean) = settingsController.setCloudSyncEnabled(enabled)
    fun setCloudSyncPrivateGroup(enabled: Boolean) = settingsController.setCloudSyncPrivateGroup(enabled)
    fun setCloudSyncDeviceName(name: String) = settingsController.setCloudSyncDeviceName(name)
    fun setCloudSyncReportPlays(enabled: Boolean) = settingsController.setCloudSyncReportPlays(enabled)
    fun refreshNotificationPermission() = settingsController.refreshNotificationPermission()
    fun openNotificationSystemSettings() = settingsController.openNotificationSystemSettings()
    fun setNotificationsEnabled(enabled: Boolean) = settingsController.setNotificationsEnabled(enabled)
    fun setNotifyNewReleases(enabled: Boolean) = settingsController.setNotifyNewReleases(enabled)
    fun setNotifyReleasesFavoriteArtistsOnly(enabled: Boolean) =
        settingsController.setNotifyReleasesFavoriteArtistsOnly(enabled)
    fun setNotifyConcerts(enabled: Boolean) = settingsController.setNotifyConcerts(enabled)
    fun setNotifyPodcasts(enabled: Boolean) = settingsController.setNotifyPodcasts(enabled)
    fun setNotifyRecommendations(enabled: Boolean) = settingsController.setNotifyRecommendations(enabled)
    fun setNotifyTrackSwitch(enabled: Boolean) = settingsController.setNotifyTrackSwitch(enabled)
    fun setNotificationsCheckIntervalMinutes(minutes: Int) =
        settingsController.setNotificationsCheckIntervalMinutes(minutes)
    fun checkNotificationsNow(silent: Boolean = false) = settingsController.checkNotificationsNow(silent)
    fun sendTestNotification() = settingsController.sendTestNotification()

    internal fun refreshNotificationSchedule() {
        val snap = currentPersistedSettings()
        notificationPollJob?.cancel()
        notificationPollJob = null
        val currentPermission = _state.value.notificationPermissionState
        if (
            released ||
            !snap.notificationsEnabled ||
            !snap.hasAnyNotificationCategoryEnabled() ||
            snap.offlineMode ||
            _state.value.uid.isBlank() ||
            currentPermission == com.yawave.app.notifications.NotificationPermissionState.Denied ||
            currentPermission == com.yawave.app.notifications.NotificationPermissionState.Unsupported
        ) {
            com.yawave.app.notifications.PlatformLocalNotifications.cancelBackgroundSchedule()
            return
        }
        val intervalMs = snap.notificationsCheckIntervalMinutes.toLong().coerceAtLeast(15L) * 60_000L
        notificationPollJob = scope.launch {
            val permission = runCatching {
                com.yawave.app.notifications.PlatformLocalNotifications.permissionState()
            }.getOrDefault(com.yawave.app.notifications.NotificationPermissionState.Denied)
            if (_state.value.notificationPermissionState != permission) {
                _state.update { it.copy(notificationPermissionState = permission) }
            }
            if (permission != com.yawave.app.notifications.NotificationPermissionState.Granted) {
                com.yawave.app.notifications.PlatformLocalNotifications.cancelBackgroundSchedule()
                return@launch
            }
            com.yawave.app.notifications.PlatformLocalNotifications.refreshBackgroundSchedule(snap)
            while (!released && _state.value.notificationsEnabled) {
                delay(intervalMs)
                if (released) break
                val latest = _state.value
                if (!latest.notificationsEnabled || latest.offlineMode || !latest.networkAvailable || latest.uid.isBlank()) {
                    continue
                }
                val livePermission = runCatching {
                    com.yawave.app.notifications.PlatformLocalNotifications.permissionState()
                }.getOrDefault(com.yawave.app.notifications.NotificationPermissionState.Denied)
                if (livePermission != com.yawave.app.notifications.NotificationPermissionState.Granted) {
                    _state.update { it.copy(notificationPermissionState = livePermission) }
                    com.yawave.app.notifications.PlatformLocalNotifications.cancelBackgroundSchedule()
                    break
                }
                settingsController.checkNotificationsNow(silent = true)
            }
        }
    }

    fun handleSyncInviteLink(uri: String) {
        val trimmed = uri.trim()
        if (!trimmed.startsWith("${SyncInvitePayload.URI_SCHEME}://", ignoreCase = true)) return
        closeModal()
        setFullscreen(false)
        navigate(AppRoute.SyncRoom)
        if (!_state.value.offlineRoomEnabled) {
            showToast(strings.offlineRoomDisabledHint)
            return
        }
        syncRoomController.joinByInviteUri(trimmed)
    }

    fun startOfflineRoomFromShare(track: Track) {
        if (!_state.value.offlineRoomEnabled) return
        val transport = effectiveOfflineRoomTransport(
            mode = _state.value.offlineRoomTransportMode,
            isMobile = getPlatform().isMobile,
        )
        val preferBleOnly = transport == OfflineRoomTransportMode.BLE
        val preferRemoteRelay = transport == OfflineRoomTransportMode.REMOTE
        closeModal()
        setFullscreen(false)

        val st = _state.value
        val hasLocalFile = OfflineMusicStore.localFilePath(track.id, st.uid) != null ||
            com.yawave.app.network.FckCensorService.localReplacementPath(
                track.id,
                allowWhenDisabled = st.uncensoredTracks,
            ) != null
        if (!hasLocalFile && (st.offlineMode || !st.networkAvailable)) {
            showToast(strings.offlineRoomTrackNotDownloadedToast)
        }

        val syncState = syncRoomController.state.value
        val wasGuest = syncState.isActive && syncState.role == SyncRole.GUEST
        val expectedTransportKind = when (transport) {
            OfflineRoomTransportMode.BLE -> TransportKind.LOCAL_BLE
            OfflineRoomTransportMode.REMOTE -> TransportKind.REMOTE_RELAY_WEBSOCKET
            OfflineRoomTransportMode.WIFI -> TransportKind.LOCAL_WIFI_WEBSOCKET
        }
        val needsStartOrRestart = !syncState.isActive ||
            syncState.role != SyncRole.HOST ||
            (syncState.transportKind != null && syncState.transportKind != expectedTransportKind)

        if (needsStartOrRestart) {
            syncRoomController.startHostRoom(
                preferHotspot = false,
                preferBleOnly = preferBleOnly,
                preferRemoteRelay = preferRemoteRelay,
            )
        }

        if (wasGuest) {
            navigate(AppRoute.SyncRoom)
            scope.launch {
                syncRoomController.state.first {
                    (!it.isActive && it.phase == SyncSessionPhase.ERROR) ||
                        (it.isActive && it.role == SyncRole.HOST && it.transportKind != null)
                }
                if (!released) {
                    playQueue(listOf(track), 0)
                }
            }
            return
        }

        val curPlayer = _state.value.player
        val currentTrack = curPlayer.currentTrack
        if (track.id != currentTrack?.id) {
            val existingIdx = curPlayer.queue.indexOfFirst { it.id == track.id }
            if (existingIdx >= 0) {
                selectQueueIndex(existingIdx)
            } else {
                playQueue(listOf(track), 0)
            }
        } else if (!needsStartOrRestart) {
            prepareCurrentTrackForHostRoom()
        }
        navigate(AppRoute.SyncRoom)
    }

    fun replaceTrackAudio(track: Track) {
        com.yawave.app.network.LocalAudioReplacements.pickAudioFileAsync(
            title = strings.replaceAudioDialogTitle,
        ) { pickedPath ->
            if (pickedPath.isNullOrBlank()) return@pickAudioFileAsync
            scope.launch {
                val replaceResult = withContext(ioDispatcher) {
                    com.yawave.app.network.LocalAudioReplacements.replaceTrackAudio(track.id, pickedPath)
                }
                replaceResult
                    .onSuccess {
                        if (preloadedNext?.trackId == track.id) {
                            clearPreloadedNext()
                        }
                        showToast(strings.localReplacementApplied)
                        val cur = _state.value.player.currentTrack
                        if (cur != null && cur.id == track.id) {
                            startTrackPlayback(cur)
                        }
                    }
                    .onFailure { err ->
                        showToast(err.message ?: strings.audioLoadFailed)
                    }
            }
        }
    }

    fun removeLocalTrackAudio(track: Track) {
        scope.launch {
            val removeResult = withContext(ioDispatcher) {
                com.yawave.app.network.LocalAudioReplacements.removeLocalAudio(track.id)
            }
            removeResult
                .onSuccess { removed ->
                    if (removed) {
                        if (preloadedNext?.trackId == track.id) {
                            clearPreloadedNext()
                        }
                        showToast(strings.localReplacementRemoved)
                        val cur = _state.value.player.currentTrack
                        if (cur != null && cur.id == track.id) {
                            startTrackPlayback(cur)
                        }
                    }
                }
                .onFailure { err ->
                    showToast(err.message ?: strings.audioLoadFailed)
                }
        }
    }

    fun exportLocalReplacements() {
        if (!com.yawave.app.network.LocalAudioReplacements.hasAnyLocalReplacements()) {
            showToast(strings.exportLocalNone)
            return
        }
        com.yawave.app.network.LocalAudioReplacements.pickZipSaveAsync(
            title = strings.settingsExportLocalReplacements,
            defaultFileName = "fckcensor-local.zip",
        ) { pickedPath ->
            if (pickedPath.isNullOrBlank()) return@pickZipSaveAsync
            scope.launch {
                val exportResult = withContext(ioDispatcher) {
                    com.yawave.app.network.LocalAudioReplacements.exportLocalZip(pickedPath)
                }
                exportResult
                    .onSuccess { stats ->
                        showToast(strings.exportLocalSuccess(stats.tracks))
                    }
                    .onFailure { err ->
                        showToast(err.message ?: strings.exportLocalNone)
                    }
            }
        }
    }

    fun importLocalReplacements() {
        com.yawave.app.network.LocalAudioReplacements.pickZipOpenAsync(
            title = strings.settingsImportLocalReplacements,
        ) { pickedPath ->
            if (pickedPath.isNullOrBlank()) return@pickZipOpenAsync
            scope.launch {
                val importResult = withContext(ioDispatcher) {
                    com.yawave.app.network.LocalAudioReplacements.importLocalZip(pickedPath)
                }
                importResult
                    .onSuccess { stats ->
                        clearPreloadedNext()
                        showToast(strings.importLocalSuccess(stats.tracks, stats.hasMetadata))
                    }
                    .onFailure { err ->
                        showToast(err.message ?: strings.audioLoadFailed)
                    }
            }
        }
    }

    fun clearCache() = settingsController.clearCache()
    fun refreshStorageBreakdown() = settingsController.refreshStorageBreakdown()
    fun clearStorageCategory(category: AppStorageCategory) = settingsController.clearStorageCategory(category)
    fun setLang(lang: String) = settingsController.setLang(lang)
    fun requestLangChange(targetLang: String) = settingsController.requestLangChange(targetLang)
    fun confirmLangChange(targetLang: String) = settingsController.confirmLangChange(targetLang)
    fun setEqEnabled(enabled: Boolean) = settingsController.setEqEnabled(enabled)
    fun selectEqPreset(presetIndex: Int) = settingsController.selectEqPreset(presetIndex)
    fun setEqPreamp(preamp: Float) = settingsController.setEqPreamp(preamp)
    fun setEqBandGain(bandIndex: Int, gainDb: Float) = settingsController.setEqBandGain(bandIndex, gainDb)
    fun resetEq() = settingsController.resetEq()
    fun setQuality(quality: Int) = settingsController.setQuality(quality)
    fun openModal(modal: ActiveModal) = settingsController.openModal(modal)
    fun openImageViewer(url: String?, title: String? = null, round: Boolean = false) =
        openImageViewer(urls = listOfNotNull(url), initialIndex = 0, title = title, round = round)

    fun openImageViewer(
        urls: List<String>,
        initialIndex: Int = 0,
        title: String? = null,
        round: Boolean = false,
    ) {
        val clean = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return
        val safeIndex = initialIndex.coerceIn(0, clean.lastIndex)
        openModal(
            ActiveModal.ImageViewer(
                urls = clean,
                initialIndex = safeIndex,
                title = title?.trim()?.takeIf { it.isNotEmpty() },
                round = round,
            ),
        )
    }
    fun closeModal() = settingsController.closeModal()
    fun startHotkeyCapture(action: HotkeyAction, slot: Int = 0) = settingsController.startHotkeyCapture(action, slot)
    fun cancelHotkeyCapture() = settingsController.cancelHotkeyCapture()
    fun assignHotkey(action: HotkeyAction, slot: Int, keyName: String) =
        settingsController.assignHotkey(action, slot, keyName)

    fun resetHotkeys() = settingsController.resetHotkeys()
    fun showToast(message: String) = settingsController.showToast(message)

    // ---------- Wave (delegated to WaveController) ----------

    fun loadWave() = waveController.loadWave()
    internal fun refreshWaveAfterReconnect() = waveController.refreshAfterReconnect()
    fun selectWheelItem(index: Int) {
        if (guardGuestPlaybackControl()) return
        waveController.selectWheelItem(index)
    }
    fun startOfflineWave() {
        if (guardGuestPlaybackControl()) return
        waveController.startOfflineWave()
    }
    fun playWave(
        seedOverride: List<String>? = null,
        titleOverride: String? = null,
        headerOverride: String? = null,
        resetSettings: Boolean = false,
    ) {
        if (guardGuestPlaybackControl()) return
        waveController.playWave(seedOverride, titleOverride, headerOverride, resetSettings)
    }

    internal fun recordWaveFeedback(kind: String, track: Track?, playedSec: Float? = null) =
        waveController.recordWaveFeedback(kind, track, playedSec)

    internal fun remainingWaveTracks(p: PlayerUiState): Int = waveController.remainingWaveTracks(p)
    internal fun maybeFetchMoreWaveTracks(advanceOnArrival: Boolean = false) =
        waveController.maybeFetchMoreWaveTracks(advanceOnArrival)

    fun loadWaveSettings() {
        if (syncRoomController.isActiveGuest) return
        waveController.loadWaveSettings()
    }
    fun selectWaveSettingOption(groupIndex: Int, optionIndex: Int) {
        if (guardGuestPlaybackControl()) return
        waveController.selectWaveSettingOption(groupIndex, optionIndex)
    }

    fun toggleWaveSetting(seed: String) {
        if (guardGuestPlaybackControl()) return
        waveController.toggleWaveSetting(seed)
    }
    fun clearWaveSettings() {
        if (guardGuestPlaybackControl()) return
        waveController.clearWaveSettings()
    }

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceTitle: String = "",
        sourceHeader: String = "",
        sourceTarget: String = "",
    ) {
        playQueueInternal(
            tracks = tracks,
            startIndex = startIndex,
            sourceTitle = sourceTitle,
            sourceHeader = sourceHeader,
            sourceTarget = sourceTarget,
            isWave = false,
        )
    }

    fun playOrToggleQueueTrack(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceTitle: String = "",
        sourceHeader: String = "",
        sourceTarget: String = "",
    ) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        val p = _state.value.player
        if (syncRoomController.isActiveGuest) {
            if (p.currentTrack?.id == tracks[idx].id) {
                val toggleAction = if (p.isPlaying) GuestActionKind.PAUSE else GuestActionKind.PLAY
                interceptGuestPlaybackAction(toggleAction)
            } else {
                interceptGuestPlaybackAction(
                    action = GuestActionKind.PLAY_TRACK,
                    targetTrack = tracks[idx].toGuestRequestedTrack(),
                )
            }
            return
        }
        if (p.currentTrack?.id == tracks[idx].id) {
            togglePlayPause()
            return
        }
        playQueue(
            tracks = tracks,
            startIndex = idx,
            sourceTitle = sourceTitle,
            sourceHeader = sourceHeader,
            sourceTarget = sourceTarget,
        )
    }

    fun playOrTogglePreviewQueueTrack(
        previewTracks: List<Track>,
        startIndex: Int = 0,
        sourceTitle: String = "",
        sourceHeader: String = "",
        sourceTarget: String = "",
    ) {
        if (previewTracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, previewTracks.lastIndex)
        val clickedTrack = previewTracks[idx]
        val target = sourceTarget.trim()
        val cur = _state.value

        if (target.isNotBlank() &&
            !cur.player.isWaveQueue &&
            sameSourceTarget(cur.player.sourceTarget.trim(), target) &&
            cur.player.queue.size > previewTracks.size
        ) {
            val existingIdx = cur.player.queue.indexOfFirst { it.id == clickedTrack.id }
            if (existingIdx >= 0) {
                if (cur.player.currentTrack?.id == clickedTrack.id) {
                    togglePlayPause()
                } else {
                    selectQueueIndex(existingIdx)
                }
                return
            }
        }

        val wasAlreadyCurrent = cur.player.currentTrack?.id == clickedTrack.id
        playOrToggleQueueTrack(
            tracks = previewTracks,
            startIndex = idx,
            sourceTitle = sourceTitle,
            sourceHeader = sourceHeader,
            sourceTarget = target,
        )
        if (wasAlreadyCurrent) return
        if (syncRoomController.isActiveGuest || isProjectingGuestQueue) return
        if (target.isBlank() || _state.value.offlineMode || !isExpandablePreviewTarget(target)) return

        val expectedQueueGen = queueSourceGeneration
        expandedQueueGeneration = -1L
        expandingQueueGeneration = expectedQueueGen
        queueExpandJob?.cancel()
        queueExpandJob = scope.launch {
            val fullTracks = fetchFullTracksForPreviewTarget(target) ?: return@launch
            if (queueSourceGeneration != expectedQueueGen) return@launch
            val latest = _state.value
            val p = latest.player
            if (p.isWaveQueue || syncRoomController.isActiveGuest || isProjectingGuestQueue) return@launch
            if (!sameSourceTarget(p.sourceTarget.trim(), target)) return@launch
            expandedQueueGeneration = expectedQueueGen
            val (mergedQueue, mergedIndex) = mergeExpandedQueue(p.queue, p.index, fullTracks)
            if (mergedQueue.size <= p.queue.size) return@launch
            if (p.shuffle) {
                shuffleOrder = buildShuffleOrder(mergedQueue.size, mergedIndex)
            }
            _state.update {
                it.copy(
                    player = it.player.copy(
                        queue = mergedQueue,
                        index = mergedIndex,
                    ),
                )
            }
            if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
                scheduleNextTrackPreload()
            }
            recomputeActiveDjPlan()
            scheduleNextTrackAnalysisIfNeeded()
            observeUpcomingQueueForSlopless(mergedQueue, mergedIndex)
            syncHostQueueToRoom()
            persistSettingsDebounced()
        }
    }

    /**
     * Expands a restored (persisted, Ynison, or history) partial playlist/album/artist queue
     * back to its full track list in the background without interrupting playback or losing
     * the currently selected track.
     */
    internal fun scheduleRestoredQueueExpansionIfNeeded() {
        val st = _state.value
        val p = st.player
        if (p.isWaveQueue || p.trailerMode || p.queue.isEmpty()) return
        if (syncRoomController.isActiveGuest || isProjectingGuestQueue) return
        val target = p.sourceTarget.trim()
        if (target.isBlank() || !isExpandablePreviewTarget(target)) return
        if (target != "offline" && (st.offlineMode || !st.networkAvailable)) return
        val expectedQueueGen = queueSourceGeneration
        if (expandedQueueGeneration == expectedQueueGen) return
        if (queueExpandJob?.isActive == true && expandingQueueGeneration == expectedQueueGen) return

        queueExpandJob?.cancel()
        expandingQueueGeneration = expectedQueueGen
        queueExpandJob = scope.launch {
            val fullTracks = fetchFullTracksForPreviewTarget(target) ?: return@launch
            if (queueSourceGeneration != expectedQueueGen) return@launch
            val latest = _state.value
            val latestP = latest.player
            if (latestP.isWaveQueue || latestP.trailerMode || syncRoomController.isActiveGuest || isProjectingGuestQueue) {
                return@launch
            }
            if (!sameSourceTarget(latestP.sourceTarget.trim(), target)) return@launch
            expandedQueueGeneration = expectedQueueGen
            val (mergedQueue, mergedIndex) = mergeExpandedQueue(latestP.queue, latestP.index, fullTracks)
            if (mergedQueue.size <= latestP.queue.size) return@launch
            if (latestP.shuffle) {
                shuffleOrder = buildShuffleOrder(mergedQueue.size, mergedIndex)
            }
            _state.update {
                it.copy(
                    player = it.player.copy(
                        queue = mergedQueue,
                        index = mergedIndex,
                    ),
                )
            }
            if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
                scheduleNextTrackPreload()
            }
            recomputeActiveDjPlan()
            scheduleNextTrackAnalysisIfNeeded()
            observeUpcomingQueueForSlopless(mergedQueue, mergedIndex)
            syncHostQueueToRoom()
            persistSettingsDebounced()
        }
    }

    private fun sameSourceTarget(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        return a == b || (isLikesTarget(a) && isLikesTarget(b))
    }

    private fun isExpandablePreviewTarget(target: String): Boolean = when {
        isLikesTarget(target) -> true
        target == "offline" -> true
        target.startsWith("playlist:") -> {
            val raw = target.removePrefix("playlist:").trim()
            val parts = raw.split(':')
            (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) ||
                (parts.size == 1 && raw.isNotBlank())
        }
        target.startsWith("playlist-uuid:") -> target.removePrefix("playlist-uuid:").trim().isNotEmpty()
        target.startsWith("album:") -> target.removePrefix("album:").trim().isNotEmpty()
        target.startsWith("artist-tracks:") -> target.removePrefix("artist-tracks:").trim().isNotEmpty()
        target.startsWith("artist:") -> target.removePrefix("artist:").trim().isNotEmpty()
        else -> false
    }

    private suspend fun fetchFullTracksForPreviewTarget(target: String): List<Track>? {
        val uid = _state.value.uid
        if (target == "offline") {
            return _state.value.downloadedTracks.takeIf { it.isNotEmpty() }
        }
        val result: Result<List<Track>> = when {
            isLikesTarget(target) -> {
                if (target.startsWith("playlist:")) {
                    val parts = target.removePrefix("playlist:").split(':')
                    if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        if (parts[0] == uid && uid.isNotEmpty()) {
                            api.likedTracks(uid)
                        } else {
                            api.playlist(parts[0], parts[1]).map { it.second }
                        }
                    } else {
                        return null
                    }
                } else {
                    if (uid.isEmpty()) return null
                    api.likedTracks(uid)
                }
            }
            target.startsWith("playlist:") -> {
                val raw = target.removePrefix("playlist:").trim()
                val parts = raw.split(':')
                if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    api.playlist(parts[0], parts[1]).map { it.second }
                } else if (parts.size == 1 && raw.isNotBlank()) {
                    api.playlistByUuid(raw).map { it.second }
                } else {
                    return null
                }
            }
            target.startsWith("playlist-uuid:") -> {
                val uuid = target.removePrefix("playlist-uuid:").trim()
                if (uuid.isEmpty()) return null
                api.playlistByUuid(uuid).map { it.second }
            }
            target.startsWith("album:") -> {
                val id = target.removePrefix("album:").trim()
                if (id.isEmpty()) return null
                api.album(id).map { it.second }
            }
            target.startsWith("artist-tracks:") -> {
                val id = target.removePrefix("artist-tracks:").trim()
                if (id.isEmpty()) return null
                api.artistTracks(id)
            }
            target.startsWith("artist:") -> {
                val id = target.removePrefix("artist:").trim()
                if (id.isEmpty()) return null
                api.artistTracks(id)
            }
            else -> return null
        }
        return result.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    internal fun playQueueInternal(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceTitle: String = "",
        sourceHeader: String = "",
        sourceTarget: String = "",
        isWave: Boolean = false,
        trailerMode: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        if (interceptGuestPlaybackAction(
                action = GuestActionKind.PLAY_TRACK,
                targetTrack = tracks[idx].toGuestRequestedTrack(),
            )
        ) {
            return
        }
        queueSourceGeneration++
        expandedQueueGeneration = queueSourceGeneration
        queueExpandJob?.cancel()
        queueExpandJob = null
        isProjectingGuestQueue = false
        if (!isWave) {
            wavePlayJob?.cancel()
            waveMoreJob?.cancel()
            waveGeneration++
            activeWaveSessionId = ""
            activeWaveStation = ""
            pendingWaveAdvance = false
            pendingWaveFeedbacks.clear()
            waveController.clearSavedOnlineWave()
        }
        val prevState = _state.value
        val prevPlayer = prevState.player
        val prevTrack = prevPlayer.currentTrack
        val prevPosSec = _playbackPositionSec.value
        val prevPlaying = prevPlayer.isPlaying && prevTrack != null && !prevPlayer.trailerMode
        val current = tracks[idx]
        val shuffleEnabled = if (isWave) false else prevPlayer.shuffle
        shuffleOrder = if (shuffleEnabled && !trailerMode) buildShuffleOrder(tracks.size, idx) else emptyList()
        _playbackPositionSec.value = 0f
        updateMediaTimeline(positionSec = 0f, playbackRate = 1f, isBuffering = true, bumpEpoch = true)
        _state.update {
            it.copy(
                player = it.player.copy(
                    queue = tracks,
                    index = idx,
                    isPlaying = true,
                    positionSec = 0f,
                    formatLabel = "",
                    sourceTitle = sourceTitle,
                    sourceHeader = sourceHeader,
                    sourceTarget = sourceTarget,
                    isWaveQueue = isWave,
                    trailerMode = trailerMode,
                    shuffle = shuffleEnabled,
                    lyrics = null,
                    lyricsLoading = true,
                    similarTracks = emptyList(),
                ),
            )
        }
        if (!trailerMode) {
            if (prevTrack != null && prevPlaying && prevTrack.id != current.id) {
                cloudSyncController.onLocalTrackEnded(
                    reason = PlayChangeReason.OTHER_TRACK,
                    positionMs = (prevPosSec * 1000f).toLong().coerceAtLeast(0L),
                )
            }
            cloudSyncController.onLocalPlaybackInitiated()
        }
        val manualPrevTrack = prevTrack?.takeIf {
            prevPlaying && !trailerMode && audioPlayer != null && it.id != current.id
        }
        val useManualDjMix = manualPrevTrack != null &&
            prevState.djMix &&
            prevState.djSettings.engineVersion == DjEngineVersion.V2 &&
            prevState.djSettings.mixOnManualSkip
        if (useManualDjMix) {
            val dj = prevState.djSettings.sanitized()
            DjTelemetryBus.snapshotOutgoingTelemetry()
            val liveBpm = DjTelemetryBus.detectedBpm.takeIf {
                it > 0f && DjTelemetryBus.bpmConfidence >= 0.35f
            }
            val curProfile = getCachedTrackProfile(manualPrevTrack.id) ?: metadataProfileFor(manualPrevTrack)
            val nextProfile = getCachedTrackProfile(current.id) ?: metadataProfileFor(current)
            val skipPlan = AutoDjPlanner.planManualSkip(
                currentProfile = curProfile,
                nextProfile = nextProfile,
                currentPosSec = prevPosSec,
                settings = dj,
            )
            val fadeSec = skipPlan.durationSec
            val resolvedSkipSettings = skipPlan.resolvedSettings
            startTrackPlayback(
                track = current,
                crossfadeSec = fadeSec,
                djMode = true,
                djSettings = resolvedSkipSettings,
                seekToSec = 0f,
                outgoingBpm = liveBpm ?: skipPlan.outgoingBpm,
                incomingBpm = skipPlan.incomingBpm,
                incomingGainTrim = if (prevState.normalizeVolume) 1.0f else skipPlan.incomingGainTrim,
                outgoingColor = manualPrevTrack.color,
                outgoingTrackId = manualPrevTrack.id,
                restartMixVisual = true,
            )
        } else {
            startTrackPlayback(current)
        }
        observeUpcomingQueueForSlopless(tracks, idx)
        syncHostQueueToRoom()
        loadTrackMetadata(current)
        if (!isWave && !trailerMode) {
            waveController.onNonWaveQueueStarted(sourceTarget = sourceTarget, trackId = current.id)
        }
        if (!trailerMode) {
            cloudSyncController.onLocalTrackStarted(
                track = current,
                positionMs = 0L,
                isPlaying = true,
                speed = _state.value.player.playbackSpeed.toDouble(),
            )
        } else {
            cloudSyncController.onLocalStateChanged()
        }
    }

    fun playNextInQueue(track: Track) {
        if (interceptGuestPlaybackAction(
                action = GuestActionKind.PLAY_NEXT,
                targetTrack = track.toGuestRequestedTrack(),
            )
        ) {
            return
        }
        if (cloudSyncController.isRemoteControlling) {
            val p = _state.value.player
            val insertAt = if (p.queue.isEmpty()) 0 else (p.index + 1).coerceAtMost(p.queue.size)
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.AddTracksToQueue(
                    tracks = listOf(YnisonTrackRef(id = track.id, albumId = track.albumId)),
                    insertIndex = insertAt,
                    trackSource = YnisonTrackSource.PhonotekaSource(
                        entity = YnisonPhonotekaEntity.SourceTrack(id = track.id, title = track.title),
                    ),
                ),
            )
            showToast(strings.trackAddedNext)
            return
        }
        if (_state.value.player.queue.isEmpty()) {
            playQueue(listOf(track), 0)
            showToast(strings.trackAddedNext)
            return
        }
        _state.update { st ->
            val p = st.player
            val insertAt = (p.index + 1).coerceAtMost(p.queue.size)
            val nextQueue = p.queue.toMutableList().apply { add(insertAt, track) }
            if (p.shuffle && shuffleOrder.isNotEmpty()) {
                val shifted = shuffleOrder.map { i -> if (i >= insertAt) i + 1 else i }.toMutableList()
                val curPos = shifted.indexOf(p.index)
                val insertShufflePos = if (curPos >= 0) curPos + 1 else shifted.size
                shifted.add(insertShufflePos, insertAt)
                shuffleOrder = shifted
            }
            st.copy(player = p.copy(queue = nextQueue))
        }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
        showToast(strings.trackAddedNext)
    }

    fun appendToQueue(track: Track) {
        if (interceptGuestPlaybackAction(
                action = GuestActionKind.APPEND_QUEUE,
                targetTrack = track.toGuestRequestedTrack(),
            )
        ) {
            return
        }
        if (cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.AddTracksToQueue(
                    tracks = listOf(YnisonTrackRef(id = track.id, albumId = track.albumId)),
                    insertIndex = null,
                    trackSource = YnisonTrackSource.PhonotekaSource(
                        entity = YnisonPhonotekaEntity.SourceTrack(id = track.id, title = track.title),
                    ),
                ),
            )
            showToast(strings.trackAddedToEnd)
            return
        }
        _state.update { st ->
            val p = st.player
            val newIdx = p.queue.size
            val nextQueue = p.queue + track
            val nextIdx = if (p.index < 0) 0 else p.index
            if (p.shuffle) {
                shuffleOrder = if (shuffleOrder.isEmpty()) {
                    buildShuffleOrder(nextQueue.size, nextIdx)
                } else {
                    shuffleOrder + newIdx
                }
            }
            st.copy(player = p.copy(queue = nextQueue, index = nextIdx))
        }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
        showToast(strings.trackAddedToEnd)
    }

    fun playNextInQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (syncRoomController.isActiveGuest) {
            if (tracks.size == 1) {
                interceptGuestPlaybackAction(
                    action = GuestActionKind.PLAY_NEXT,
                    targetTrack = tracks.first().toGuestRequestedTrack(),
                )
            } else {
                showToast(strings.guestActionSingleTrackOnly)
            }
            return
        }
        if (cloudSyncController.isRemoteControlling) {
            val p = _state.value.player
            val insertAt = if (p.queue.isEmpty()) 0 else (p.index + 1).coerceAtMost(p.queue.size)
            val first = tracks.first()
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.AddTracksToQueue(
                    tracks = tracks.map { YnisonTrackRef(id = it.id, albumId = it.albumId) },
                    insertIndex = insertAt,
                    trackSource = YnisonTrackSource.PhonotekaSource(
                        entity = YnisonPhonotekaEntity.SourceTrack(id = first.id, title = first.title),
                    ),
                ),
            )
            showToast(strings.tracksAddedNext)
            return
        }
        if (_state.value.player.queue.isEmpty()) {
            playQueue(tracks, 0)
            showToast(strings.tracksAddedNext)
            return
        }
        _state.update { st ->
            val p = st.player
            val insertAt = (p.index + 1).coerceAtMost(p.queue.size)
            val nextQueue = p.queue.toMutableList().apply { addAll(insertAt, tracks) }
            if (p.shuffle && shuffleOrder.isNotEmpty()) {
                val shifted = shuffleOrder.map { i -> if (i >= insertAt) i + tracks.size else i }.toMutableList()
                val curPos = shifted.indexOf(p.index)
                val insertShufflePos = if (curPos >= 0) curPos + 1 else shifted.size
                shifted.addAll(insertShufflePos, (insertAt until insertAt + tracks.size).toList())
                shuffleOrder = shifted
            }
            st.copy(player = p.copy(queue = nextQueue))
        }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
        showToast(strings.tracksAddedNext)
    }

    fun appendToQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (syncRoomController.isActiveGuest) {
            if (tracks.size == 1) {
                interceptGuestPlaybackAction(
                    action = GuestActionKind.APPEND_QUEUE,
                    targetTrack = tracks.first().toGuestRequestedTrack(),
                )
            } else {
                showToast(strings.guestActionSingleTrackOnly)
            }
            return
        }
        if (cloudSyncController.isRemoteControlling) {
            val first = tracks.first()
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.AddTracksToQueue(
                    tracks = tracks.map { YnisonTrackRef(id = it.id, albumId = it.albumId) },
                    insertIndex = null,
                    trackSource = YnisonTrackSource.PhonotekaSource(
                        entity = YnisonPhonotekaEntity.SourceTrack(id = first.id, title = first.title),
                    ),
                ),
            )
            showToast(strings.tracksAddedToEnd)
            return
        }
        _state.update { st ->
            val p = st.player
            val startIdx = p.queue.size
            val nextQueue = p.queue + tracks
            val nextIdx = if (p.index < 0) 0 else p.index
            if (p.shuffle) {
                shuffleOrder = if (shuffleOrder.isEmpty()) {
                    buildShuffleOrder(nextQueue.size, nextIdx)
                } else {
                    shuffleOrder + (startIdx until startIdx + tracks.size)
                }
            }
            st.copy(player = p.copy(queue = nextQueue, index = nextIdx))
        }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
        showToast(strings.tracksAddedToEnd)
    }

    fun removeFromQueue(indices: List<Int>, fromCloudSync: Boolean = false) {
        if (indices.isEmpty()) return
        if (guardGuestPlaybackControl()) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.RemoveFromQueue(indices))
            return
        }
        val p = _state.value.player
        val validIndices = indices.filter { it in p.queue.indices }.toSet()
        if (validIndices.isEmpty()) return
        val currentRemoved = p.index in validIndices
        val nextQueue = p.queue.filterIndexed { idx, _ -> idx !in validIndices }
        if (nextQueue.isEmpty()) {
            metadataJob?.cancel()
            stopPlayback()
            _state.update {
                it.copy(
                    player = it.player.copy(
                        queue = emptyList(),
                        index = -1,
                        lyrics = null,
                        lyricsLoading = false,
                        similarTracks = emptyList(),
                    ),
                )
            }
            shuffleOrder = emptyList()
            syncHostQueueToRoom()
            cloudSyncController.onLocalStateChanged()
            return
        }
        val removedBefore = validIndices.count { it < p.index }
        val nextIndex = (p.index - removedBefore).coerceIn(0, nextQueue.lastIndex)
        shuffleOrder = if (p.shuffle) buildShuffleOrder(nextQueue.size, nextIndex) else emptyList()
        val clearMetadataForPausedSwitch = currentRemoved && !p.isPlaying
        _state.update { st ->
            st.copy(
                player = st.player.copy(
                    queue = nextQueue,
                    index = nextIndex,
                    lyrics = if (clearMetadataForPausedSwitch) null else st.player.lyrics,
                    lyricsLoading = if (clearMetadataForPausedSwitch) false else st.player.lyricsLoading,
                    similarTracks = if (clearMetadataForPausedSwitch) emptyList() else st.player.similarTracks,
                ),
            )
        }
        if (currentRemoved && p.isPlaying) {
            selectQueueIndexInternal(nextIndex, recordFeedback = false)
        } else {
            if (clearMetadataForPausedSwitch) {
                nextQueue.getOrNull(nextIndex)?.let(::loadTrackMetadata)
            }
            if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
                scheduleNextTrackPreload()
            }
            recomputeActiveDjPlan()
            scheduleNextTrackAnalysisIfNeeded()
            syncHostQueueToRoom()
        }
        cloudSyncController.onLocalStateChanged()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int, fromCloudSync: Boolean = false) {
        if (fromIndex == toIndex) return
        if (guardGuestPlaybackControl()) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.MoveInQueue(sourceIndex = fromIndex, destinationIndex = toIndex),
            )
            return
        }
        val p = _state.value.player
        if (fromIndex !in p.queue.indices || toIndex !in p.queue.indices) return
        val nextQueue = p.queue.toMutableList()
        val moved = nextQueue.removeAt(fromIndex)
        nextQueue.add(toIndex, moved)
        val nextIndex = when {
            p.index == fromIndex -> toIndex
            fromIndex < p.index && toIndex >= p.index -> p.index - 1
            fromIndex > p.index && toIndex <= p.index -> p.index + 1
            else -> p.index
        }
        if (p.shuffle) {
            shuffleOrder = buildShuffleOrder(nextQueue.size, nextIndex)
        }
        _state.update { st ->
            st.copy(player = st.player.copy(queue = nextQueue, index = nextIndex))
        }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
    }

    fun setPlaybackSpeed(speed: Float, fromCloudSync: Boolean = false) {
        if (!speed.isFinite()) return
        val clamped = speed.coerceIn(0.5f, 2.0f)
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.SetPlaybackSpeed(clamped.toDouble()))
            return
        }
        if (_state.value.player.playbackSpeed == clamped) return
        _state.update { st -> st.copy(player = st.player.copy(playbackSpeed = clamped)) }
        audioPlayer?.setPlaybackRate(clamped)
        updateMediaTimeline(positionSec = _playbackPositionSec.value, playbackRate = clamped)
        val p = _state.value.player
        cloudSyncController.onLocalPlaybackStatusChanged(
            isPlaying = p.isPlaying,
            positionMs = (_playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L),
            durationMs = p.currentTrack?.durationMs?.coerceAtLeast(0L) ?: 0L,
            speed = clamped.toDouble(),
        )
    }

    fun play() {
        if (cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.Play)
            return
        }
        val p = _state.value.player
        if (p.currentTrack == null || !p.isPlaying) {
            togglePlayPause()
        }
    }

    fun pause() {
        if (cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.Pause)
            return
        }
        val p = _state.value.player
        if (p.currentTrack != null && p.isPlaying) {
            togglePlayPause()
        }
    }

    /** Keep the queue ready for Play while releasing the decoder and any local files. */
    fun stopPlayback() {
        // Invalidate callbacks before cancellation can deliver a final stream or wave event.
        playbackGeneration++
        playbackPauseGeneration++
        lastTrackSwitchAtMs = 0L
        lastSwitchedTrackId = null
        waveGeneration++
        pendingWaveAdvance = false
        pendingSeekSec = null
        streamLoadJob?.cancel()
        queueExpandJob?.cancel()
        queueExpandJob = null
        sloplessCheckJob?.cancel()
        wavePlayJob?.cancel()
        waveMoreJob?.cancel()
        clearPreloadedNext()
        cancelTrackAnalysisJobs()
        updateDjAnalysisInProgress()
        djMixOutBypassedForGen = -1L
        crossfadeActiveUntilMs = 0L
        bufferingStartedAtMs = 0L
        clearMixVisual()
        stopUnavailablePlayback()
        _playbackPositionSec.value = 0f
        updateMediaTimeline(positionSec = 0f, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
        _state.update {
            it.copy(
                player = it.player.copy(isPlaying = false, positionSec = 0f, formatLabel = ""),
                wave = it.wave.copy(loading = false),
                activeDjPlan = null,
            )
        }
        lastPlayedAtMs = currentEpochMillis()
        persistSettingsDebounced()
    }

    fun togglePlayPause() {
        val p = _state.value.player
        val toggleAction = if (p.isPlaying) GuestActionKind.PAUSE else GuestActionKind.PLAY
        if (interceptGuestPlaybackAction(toggleAction)) return
        if (cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                if (p.isPlaying) YnisonPlayerCommand.Pause else YnisonPlayerCommand.Play,
            )
            return
        }
        val current = p.currentTrack
        if (current == null) {
            playWave()
            return
        }
        if (p.isPlaying) {
            playbackPauseGeneration++
            crossfadeActiveUntilMs = 0L
            playbackWatchdog?.cancel()
            updateListenedTime(false)
            clearMixVisual()
            val pausePos = _playbackPositionSec.value
            updateMediaTimeline(positionSec = pausePos, isBuffering = false, bumpEpoch = true)
            _state.update { it.copy(player = it.player.copy(isPlaying = false, positionSec = pausePos)) }
            if (syncRoomController.isActiveHost) {
                syncRoomController.onHostPause()
            }
            if (audioPlayer != null) {
                audioPlayer.pause()
            } else {
                tickerJob?.cancel()
            }
            lastPlayedAtMs = currentEpochMillis()
            persistSettingsDebounced()
            cloudSyncController.onLocalPlaybackStatusChanged(
                isPlaying = false,
                positionMs = (pausePos * 1000f).toLong().coerceAtLeast(0L),
                durationMs = current.durationMs.coerceAtLeast(0L),
                speed = p.playbackSpeed.toDouble(),
            )
        } else {
            val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
            val effectiveDur = if (p.trailerMode) {
                if (p.durationSec > 0f) minOf(p.durationSec, trailerLimitSec) else trailerLimitSec
            } else {
                p.durationSec
            }
            if (audioPlayer != null) {
                val audioStatus = audioPlayer.state.value.status
                val currentPos = _playbackPositionSec.value
                val atEnd = audioStatus == PlaybackStatus.Ended ||
                        (effectiveDur > 0f && currentPos >= effectiveDur)
                when {
                    activeAudioGen != playbackGeneration ||
                            audioStatus == PlaybackStatus.Idle ||
                            audioStatus == PlaybackStatus.Error -> {
                        val startPos = if (atEnd) 0f else currentPos
                        _playbackPositionSec.value = startPos
                        updateMediaTimeline(positionSec = startPos, playbackRate = 1f, isBuffering = true, bumpEpoch = true)
                        _state.update {
                            it.copy(player = it.player.copy(isPlaying = true, positionSec = startPos))
                        }
                        startTrackPlayback(current, startPositionSec = startPos)
                    }

                    atEnd -> restartCurrentTrack()
                    else -> {
                        updateMediaTimeline(positionSec = currentPos, isBuffering = false, bumpEpoch = true)
                        _state.update { it.copy(player = it.player.copy(isPlaying = true, positionSec = currentPos)) }
                        if (syncRoomController.isActiveHost && syncRoomController.hasLoadedHostTrack(current.id)) {
                            syncRoomController.onHostPlay()
                        } else {
                            audioPlayer.play()
                        }
                        armPlaybackWatchdog()
                    }
                }
            } else {
                val currentPos = _playbackPositionSec.value
                val atEnd = effectiveDur > 0f && currentPos >= effectiveDur
                if (atEnd) {
                    restartCurrentTrack()
                } else {
                    _state.update {
                        it.copy(player = it.player.copy(isPlaying = true, positionSec = currentPos))
                    }
                    startTicker()
                }
            }
            val latestP = _state.value.player
            if (latestP.isPlaying && !latestP.trailerMode) {
                scheduleRestoredQueueExpansionIfNeeded()
                cloudSyncController.onLocalPlaybackInitiated()
                cloudSyncController.onLocalPlaybackStatusChanged(
                    isPlaying = true,
                    positionMs = (_playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L),
                    durationMs = (latestP.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
                    speed = latestP.playbackSpeed.toDouble(),
                )
            }
        }
    }

    fun nextTrack(fromCloudSync: Boolean = false) {
        if (interceptGuestPlaybackAction(GuestActionKind.SKIP_NEXT)) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.Next)
            return
        }
        val p = _state.value.player
        if (p.queue.isEmpty()) return
        if (p.repeatMode == RepeatMode.One) {
            restartCurrentTrack()
            cloudSyncController.onLocalPlaybackStatusChanged(
                isPlaying = true,
                positionMs = 0L,
                durationMs = (p.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
                speed = p.playbackSpeed.toDouble(),
            )
            return
        }
        val nextIdx = computeNextIndex(p, reshuffleOnWrap = true)
        if (nextIdx != null) {
            if (p.isWaveQueue) {
                recordWaveFeedback("skip", p.currentTrack, _playbackPositionSec.value)
            }
            cloudSyncController.onLocalTrackEnded(
                reason = PlayChangeReason.SKIP,
                positionMs = (_playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L),
            )
            selectQueueIndexWithOptionalManualDjMix(nextIdx, recordFeedback = false)
            notifyCloudSyncAfterLocalQueueSelection(fromCloudSync)
        } else if (p.isWaveQueue) {
            recordWaveFeedback("skip", p.currentTrack, _playbackPositionSec.value)
            maybeFetchMoreWaveTracks(advanceOnArrival = true)
        }
    }

    fun prevTrack(force: Boolean = false, fromCloudSync: Boolean = false) {
        if (interceptGuestPlaybackAction(GuestActionKind.SKIP_PREV)) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.Prev(force = force))
            return
        }
        val p = _state.value.player
        if (p.queue.isEmpty()) return
        if (!force && _playbackPositionSec.value > 3f) {
            seekToPosition(0f, fromCloudSync = fromCloudSync)
            return
        }
        val prevIdx = computePrevIndex(p)
        if (prevIdx == null || prevIdx == p.index) {
            seekToPosition(0f, fromCloudSync = fromCloudSync)
            return
        }
        cloudSyncController.onLocalTrackEnded(
            reason = PlayChangeReason.BACK_SKIP,
            positionMs = (_playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L),
        )
        selectQueueIndexWithOptionalManualDjMix(prevIdx, recordFeedback = true)
        notifyCloudSyncAfterLocalQueueSelection(fromCloudSync)
    }

    fun selectQueueIndex(index: Int, fromCloudSync: Boolean = false) {
        val p = _state.value.player
        if (syncRoomController.isActiveGuest) {
            if (index == p.index && p.currentTrack != null) {
                val toggleAction = if (p.isPlaying) GuestActionKind.PAUSE else GuestActionKind.PLAY
                interceptGuestPlaybackAction(toggleAction)
            } else {
                interceptGuestPlaybackAction(
                    action = GuestActionKind.SELECT_QUEUE_INDEX,
                    targetQueueIndex = index,
                    targetTrack = p.queue.getOrNull(index)?.toGuestRequestedTrack(),
                )
            }
            return
        }
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(YnisonPlayerCommand.PlayItem(index))
            return
        }
        if (index == p.index && p.currentTrack != null) {
            togglePlayPause()
            return
        }
        if (p.currentTrack != null && p.isPlaying) {
            cloudSyncController.onLocalTrackEnded(
                reason = PlayChangeReason.OTHER_TRACK,
                positionMs = (_playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L),
            )
        }
        selectQueueIndexWithOptionalManualDjMix(index, recordFeedback = true)
        notifyCloudSyncAfterLocalQueueSelection(fromCloudSync)
    }

    private fun notifyCloudSyncAfterLocalQueueSelection(fromCloudSync: Boolean) {
        val st = _state.value
        if (!fromCloudSync &&
            !cloudSyncController.isRemoteControlling &&
            st.cloudSyncEnabled &&
            st.cloudSync.activeDevice?.isSelf != true
        ) {
            cloudSyncController.onLocalPlaybackInitiated()
        } else {
            cloudSyncController.onLocalStateChanged()
        }
    }

    private fun computeSafeCueInSec(rawCueInSec: Float, track: Track?, fadeSec: Float): Float {
        val skip = rawCueInSec.coerceAtLeast(0f)
        if (skip <= 0f) return 0f
        val nextDur = (track?.durationMs ?: 0L) / 1000f
        return if (nextDur > 0f) {
            minOf(skip, (nextDur - fadeSec - 5f).coerceAtLeast(0f)).coerceAtLeast(0f)
        } else {
            skip
        }
    }

    private fun selectQueueIndexWithOptionalManualDjMix(
        index: Int,
        recordFeedback: Boolean,
    ) {
        val st = _state.value
        val p = st.player
        if (index in p.queue.indices &&
            st.djMix &&
            st.djSettings.engineVersion == DjEngineVersion.V2 &&
            st.djSettings.mixOnManualSkip &&
            p.isPlaying &&
            !p.trailerMode
        ) {
            val dj = st.djSettings.sanitized()
            val currentTrack = p.currentTrack
            val nextTrack = p.queue[index]
            DjTelemetryBus.snapshotOutgoingTelemetry()
            val liveBpm = DjTelemetryBus.detectedBpm.takeIf {
                it > 0f && DjTelemetryBus.bpmConfidence >= 0.35f
            }
            val curProfile = currentTrack?.let { getCachedTrackProfile(it.id) ?: metadataProfileFor(it) }
            val nextProfile = getCachedTrackProfile(nextTrack.id) ?: metadataProfileFor(nextTrack)
            val skipPlan = if (curProfile != null) {
                AutoDjPlanner.planManualSkip(
                    currentProfile = curProfile,
                    nextProfile = nextProfile,
                    currentPosSec = _playbackPositionSec.value,
                    settings = dj,
                )
            } else {
                null
            }
            val fadeSec = skipPlan?.durationSec ?: dj.manualSkipDurationSec
            val resolvedSkipSettings = skipPlan?.resolvedSettings ?: dj.copy(
                engineVersion = DjEngineVersion.V2,
                durationSec = fadeSec,
            )
            selectQueueIndexInternal(
                index = index,
                recordFeedback = recordFeedback,
                crossfadeSec = fadeSec,
                djMode = true,
                djSettings = resolvedSkipSettings,
                seekToSec = 0f,
                outgoingBpm = liveBpm ?: skipPlan?.outgoingBpm,
                incomingBpm = skipPlan?.incomingBpm,
                incomingGainTrim = if (st.normalizeVolume) 1.0f else skipPlan?.incomingGainTrim,
                restartMixVisual = true,
            )
        } else {
            selectQueueIndexInternal(index, recordFeedback = recordFeedback)
        }
    }

    internal fun selectQueueIndexInternal(
        index: Int,
        recordFeedback: Boolean,
        crossfadeSec: Float = 0f,
        djMode: Boolean = false,
        djSettings: DjMixSettings = DjMixSettings(),
        seekToSec: Float = 0f,
        outgoingBpm: Float? = null,
        incomingBpm: Float? = null,
        incomingGainTrim: Float? = null,
        restartMixVisual: Boolean = false,
    ) {
        val p = _state.value.player
        if (index !in p.queue.indices) return
        waveController.clearPendingAdvance()
        isProjectingGuestQueue = false
        val prevTrack = p.currentTrack
        val track = p.queue[index]
        if (!waveController.validateOfflineSelection(track)) return
        if (p.isWaveQueue) {
            if (recordFeedback && prevTrack != null && index != p.index) {
                val curPos = _playbackPositionSec.value
                val finished = p.durationSec > 0f && curPos >= (p.durationSec - 2f).coerceAtLeast(0f)
                recordWaveFeedback(if (finished) "trackFinished" else "skip", prevTrack, curPos)
            }
        }
        if (p.shuffle && (shuffleOrder.size != p.queue.size || index !in shuffleOrder)) {
            shuffleOrder = buildShuffleOrder(p.queue.size, index)
        }
        val outgoingColor = prevTrack?.color
        val outgoingTrackId = prevTrack?.id.orEmpty()
        val initialPos = seekToSec.coerceAtLeast(0f)
        _playbackPositionSec.value = initialPos
        updateMediaTimeline(positionSec = initialPos, playbackRate = 1f, isBuffering = true, bumpEpoch = true)
        _state.update {
            it.copy(
                player = it.player.copy(
                    index = index,
                    isPlaying = true,
                    positionSec = initialPos,
                    formatLabel = "",
                    lyrics = null,
                    lyricsLoading = true,
                    similarTracks = emptyList(),
                ),
            )
        }
        startTrackPlayback(
            track = track,
            crossfadeSec = crossfadeSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
            outgoingColor = outgoingColor,
            outgoingTrackId = outgoingTrackId,
            restartMixVisual = restartMixVisual,
        )
        loadTrackMetadata(track)
        syncHostQueueToRoom()
        if (!p.trailerMode) {
            cloudSyncController.onLocalTrackStarted(
                track = track,
                positionMs = (initialPos * 1000f).toLong().coerceAtLeast(0L),
                isPlaying = true,
                speed = _state.value.player.playbackSpeed.toDouble(),
            )
        }
        if (p.isWaveQueue) {
            maybeFetchMoreWaveTracks()
        }
    }

    fun seekTo(fraction: Float) {
        val p = _state.value.player
        val sec = fraction.coerceIn(0f, 1f) * p.durationSec
        seekToPosition(sec)
    }

    fun seekBy(deltaSec: Float) {
        val p = _state.value.player
        if (p.currentTrack == null) return
        seekToPosition(_playbackPositionSec.value + deltaSec)
    }

    private fun activePlannedMixOutSec(
        st: AppUiState,
        p: PlayerUiState,
        track: Track? = p.currentTrack,
    ): Float? {
        if (!st.djMix || st.djSettings.engineVersion != DjEngineVersion.V2) return null
        if (p.trailerMode || p.repeatMode == RepeatMode.One) return null
        val dj = st.djSettings.sanitized()
        val currentTrack = track ?: return null
        val nextTrack = computeNextIndex(p, reshuffleOnWrap = false)?.let { p.queue.getOrNull(it) }
            ?: return null
        val curDur = p.durationSec.takeIf { it > 0f } ?: (currentTrack.durationMs / 1000f)
        return if (dj.v2Mode == DjV2Mode.Auto) {
            if (currentTrack.isNonMusic() || curDur < dj.minTrackLengthSec) return null
            val plan = st.activeDjPlan?.takeIf {
                it.currentTrackId == currentTrack.id && it.nextTrackId == nextTrack.id
            } ?: AutoDjPlanner.plan(
                currentProfile = getCachedTrackProfile(currentTrack.id) ?: metadataProfileFor(currentTrack),
                nextProfile = getCachedTrackProfile(nextTrack.id) ?: metadataProfileFor(nextTrack),
                settings = dj,
            )
            plan.mixOutSec.takeIf { it < curDur - plan.durationSec - 4f }
        } else {
            if (curDur < dj.minTrackLengthSec || curDur <= dj.durationSec + 5f) return null
            val nxtDur = (nextTrack.durationMs / 1000f).coerceAtLeast(1f)
            val manual = AutoDjPlanner.resolveManualCuePoints(
                currentDurSec = curDur,
                nextDurSec = nxtDur,
                currentProfile = getCachedTrackProfile(currentTrack.id) ?: metadataProfileFor(currentTrack),
                nextProfile = getCachedTrackProfile(nextTrack.id) ?: metadataProfileFor(nextTrack),
                settings = dj,
            )
            manual.mixOutSec.takeIf { it < curDur - manual.durationSec - 4f }
        }
    }

    fun seekToPosition(sec: Float, fromCloudSync: Boolean = false) {
        if (!sec.isFinite()) return
        val st = _state.value
        val p = st.player
        val maxSec = if (p.trailerMode) {
            val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
            if (p.durationSec > 0f) minOf(p.durationSec, trailerLimitSec) else trailerLimitSec
        } else {
            p.durationSec
        }
        val clamped = if (maxSec > 0f) sec.coerceIn(0f, maxSec) else sec.coerceAtLeast(0f)
        if (interceptGuestPlaybackAction(
                action = GuestActionKind.SEEK,
                targetPositionMs = (clamped * 1000f).toLong().coerceAtLeast(0L),
            )
        ) {
            return
        }
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.Seek((clamped * 1000f).toLong().coerceAtLeast(0L)),
            )
            return
        }
        updateListenedTime(false)
        playbackWatchdog?.cancel()
        val mixOutSec = activePlannedMixOutSec(st, p)
        if (mixOutSec != null) {
            if (clamped >= mixOutSec - 0.5f) {
                djMixOutBypassedForGen = playbackGeneration
            } else if (clamped < mixOutSec - 1.5f) {
                djMixOutBypassedForGen = -1L
            }
        }
        trailerLimitHandledForGen = -1L
        clearMixVisual()
        _playbackPositionSec.value = clamped
        updateMediaTimeline(positionSec = clamped, bumpEpoch = true)
        _state.update { it.copy(player = it.player.copy(positionSec = clamped)) }
        if (audioPlayer != null) {
            if (activeAudioGen == playbackGeneration) {
                trackEndedHandledForGen = -1L
                if (syncRoomController.isActiveHost && syncRoomController.hasLoadedHostTrack(p.currentTrack?.id)) {
                    syncRoomController.onHostSeek((clamped * 1000f).toLong())
                } else {
                    audioPlayer.seekTo(clamped)
                }
            } else {
                pendingSeekSec = clamped
            }
        }
        lastPlayedAtMs = currentEpochMillis()
        persistSettingsDebounced()
        armPlaybackWatchdog()
        cloudSyncController.onLocalPlaybackStatusChanged(
            isPlaying = p.isPlaying,
            positionMs = (clamped * 1000f).toLong().coerceAtLeast(0L),
            durationMs = (p.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
            speed = p.playbackSpeed.toDouble(),
        )
    }

    fun setVolume(volume: Float, fromCloudSync: Boolean = false) {
        val v = volume.coerceIn(0f, 1f)
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            val remoteDev = _state.value.cloudSync.activeDevice
            if (remoteDev != null) {
                cloudSyncController.setDeviceVolume(remoteDev.id, v)
            }
            return
        }
        val muted = v == 0f
        _state.update { it.copy(player = it.player.copy(volume = v, muted = muted)) }
        audioPlayer?.setVolume(v)
        audioPlayer?.setMuted(muted)
        persistSettingsDebounced()
        if (!fromCloudSync) {
            cloudSyncController.onLocalVolumeChanged(v, muted)
        }
    }

    fun toggleMute() {
        if (cloudSyncController.isRemoteControlling) {
            val remoteDev = _state.value.cloudSync.activeDevice
            if (remoteDev != null) {
                val nextVol = if (remoteDev.volume > 0f) 0f else 0.5f
                cloudSyncController.setDeviceVolume(remoteDev.id, nextVol)
            }
            return
        }
        val p = _state.value.player
        val nextMuted = !p.muted
        val nextVolume = if (!nextMuted && p.volume == 0f) 0.5f else p.volume
        _state.update { it.copy(player = it.player.copy(volume = nextVolume, muted = nextMuted)) }
        audioPlayer?.setVolume(nextVolume)
        audioPlayer?.setMuted(nextMuted)
        persistSettingsNow()
        cloudSyncController.onLocalVolumeChanged(nextVolume, nextMuted)
    }

    fun setShuffle(enabled: Boolean, fromCloudSync: Boolean = false) {
        if (guardGuestPlaybackControl()) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.SetShuffleMode(
                    if (enabled) YnisonShuffleMode.SHUFFLE_MODE_ON else YnisonShuffleMode.SHUFFLE_MODE_OFF_BY_DEFAULT,
                ),
            )
            return
        }
        val p = _state.value.player
        if (p.isWaveQueue || p.shuffle == enabled) return
        shuffleOrder = if (enabled && p.queue.isNotEmpty()) {
            val cur = p.index.coerceIn(0, p.queue.lastIndex)
            buildShuffleOrder(p.queue.size, cur)
        } else {
            emptyList()
        }
        _state.update { it.copy(player = it.player.copy(shuffle = enabled)) }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        persistSettingsNow()
        cloudSyncController.onLocalOptionsChanged()
    }

    fun toggleShuffle() {
        setShuffle(!_state.value.player.shuffle)
    }

    fun setRepeatMode(mode: RepeatMode, fromCloudSync: Boolean = false) {
        if (guardGuestPlaybackControl()) return
        if (!fromCloudSync && cloudSyncController.isRemoteControlling) {
            cloudSyncController.sendRemoteCommand(
                YnisonPlayerCommand.SetRepeatMode(YnisonQueueMapper.toYnisonRepeatMode(mode)),
            )
            return
        }
        if (_state.value.player.repeatMode == mode) return
        _state.update { st -> st.copy(player = st.player.copy(repeatMode = mode)) }
        if (preloadedTriggeredForGen == playbackGeneration || (audioPlayer == null && _state.value.player.isPlaying)) {
            scheduleNextTrackPreload()
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        persistSettingsNow()
        cloudSyncController.onLocalOptionsChanged()
    }

    fun cycleRepeat() {
        val next = when (_state.value.player.repeatMode) {
            RepeatMode.Off -> RepeatMode.All
            RepeatMode.All -> RepeatMode.One
            RepeatMode.One -> RepeatMode.Off
        }
        setRepeatMode(next)
    }

    fun setFullscreen(open: Boolean) {
        _state.update {
            it.copy(
                player = it.player.copy(
                    fullscreenOpen = open,
                    sidePanel = if (open) it.player.sidePanel else PlayerSidePanel.None,
                ),
            )
        }
    }

    fun toggleSidePanel(panel: PlayerSidePanel) {
        var shouldFetchLyrics: Track? = null
        _state.update { st ->
            shouldFetchLyrics = null
            val next = if (!st.player.fullscreenOpen) {
                panel
            } else if (st.player.sidePanel == panel) {
                PlayerSidePanel.None
            } else {
                panel
            }
            if (next == PlayerSidePanel.Lyrics && st.player.lyrics == null && !st.player.lyricsLoading) {
                shouldFetchLyrics = st.player.currentTrack
            }
            st.copy(
                player = st.player.copy(
                    sidePanel = next,
                    fullscreenOpen = if (next != PlayerSidePanel.None) true else st.player.fullscreenOpen,
                ),
            )
        }
        shouldFetchLyrics?.let { track ->
            scope.launch {
                _state.update { it.copy(player = it.player.copy(lyricsLoading = true)) }
                val lyrics = loadLyricsForTrack(track)
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { it.copy(player = it.player.copy(lyrics = lyrics, lyricsLoading = false)) }
                    maybeAutoSyncCurrentTrackLyrics()
                }
            }
        }
    }

    private fun buildShuffleOrder(size: Int, currentIndex: Int): List<Int> {
        if (size <= 0) return emptyList()
        val cur = currentIndex.coerceIn(0, size - 1)
        val rest = (0 until size).filter { it != cur }.shuffled()
        return listOf(cur) + rest
    }

    internal fun computeNextIndex(p: PlayerUiState, reshuffleOnWrap: Boolean): Int? {
        if (p.queue.isEmpty()) return null
        if (p.trailerMode) {
            return if (p.index + 1 < p.queue.size) p.index + 1 else null
        }
        if (p.shuffle) {
            if (shuffleOrder.size != p.queue.size || p.index !in shuffleOrder) {
                shuffleOrder = buildShuffleOrder(p.queue.size, p.index.coerceIn(0, p.queue.lastIndex))
            }
            val pos = shuffleOrder.indexOf(p.index)
            if (pos in 0 until shuffleOrder.lastIndex) {
                return shuffleOrder[pos + 1]
            }
            if (p.repeatMode == RepeatMode.All && !p.isWaveQueue) {
                if (reshuffleOnWrap && p.queue.size > 1) {
                    val fresh = p.queue.indices.shuffled().toMutableList()
                    if (fresh.first() == p.index) {
                        val swap = fresh[1]
                        fresh[1] = fresh[0]
                        fresh[0] = swap
                    }
                    shuffleOrder = fresh
                }
                return shuffleOrder.firstOrNull()
            }
            return null
        }
        return when {
            p.index + 1 < p.queue.size -> p.index + 1
            p.repeatMode == RepeatMode.All && !p.isWaveQueue -> 0
            else -> null
        }
    }

    private fun computePrevIndex(p: PlayerUiState): Int? {
        if (p.queue.isEmpty()) return null
        if (p.trailerMode) {
            return if (p.index > 0) p.index - 1 else null
        }
        if (p.shuffle) {
            if (shuffleOrder.size != p.queue.size || p.index !in shuffleOrder) {
                shuffleOrder = buildShuffleOrder(p.queue.size, p.index.coerceIn(0, p.queue.lastIndex))
            }
            val pos = shuffleOrder.indexOf(p.index)
            return when {
                pos > 0 -> shuffleOrder[pos - 1]
                p.repeatMode == RepeatMode.All && shuffleOrder.isNotEmpty() -> shuffleOrder.last()
                else -> null
            }
        }
        return when {
            p.index > 0 -> p.index - 1
            p.repeatMode == RepeatMode.All -> p.queue.lastIndex
            else -> null
        }
    }

    private fun restartCurrentTrack() {
        val p = _state.value.player
        val current = p.currentTrack ?: return
        trailerLimitHandledForGen = -1L
        djMixOutBypassedForGen = -1L
        _playbackPositionSec.value = 0f
        _state.update { it.copy(player = it.player.copy(positionSec = 0f, isPlaying = true)) }
        if (audioPlayer != null) {
            val st = audioPlayer.state.value.status
            if (activeAudioGen == playbackGeneration && st != PlaybackStatus.Idle && st != PlaybackStatus.Error) {
                trackEndedHandledForGen = -1L
                trailerLimitHandledForGen = -1L
                audioPlayer.seekTo(0f)
                audioPlayer.play()
            } else {
                startTrackPlayback(current, startPositionSec = 0f)
            }
        } else {
            startTicker()
        }
    }

    internal fun preloadFckCensorCatalog() {
        if (_state.value.offlineMode || !_state.value.networkAvailable) return
        scope.launch {
            if (!_state.value.offlineMode && _state.value.networkAvailable) {
                runCatching { com.yawave.app.network.FckCensorService.ensureLoaded(api.client) }
            }
        }
    }

    fun observeTrackForSlopless(track: Track) {
        observeTracksForSlopless(listOf(track))
    }

    fun observeTracksForSlopless(tracks: Collection<Track>) {
        if (tracks.isEmpty()) return
        val st = _state.value
        var queuedAny = false
        for (track in tracks) {
            val id = track.id.trim()
            if (id.isEmpty()) continue
            observedSloplessTracks.remove(id)
            observedSloplessTracks[id] = track
            while (observedSloplessTracks.size > 400) {
                val oldestKey = observedSloplessTracks.entries.firstOrNull()?.key ?: break
                observedSloplessTracks.remove(oldestKey)
            }
            if (st.sloplessEnabled) {
                pendingSloplessTracks.remove(id)
                pendingSloplessTracks[id] = track
                while (pendingSloplessTracks.size > 200) {
                    val oldestKey = pendingSloplessTracks.entries.firstOrNull()?.key ?: break
                    pendingSloplessTracks.remove(oldestKey)
                }
                queuedAny = true
            }
        }
        if (!st.sloplessEnabled || !queuedAny) return

        val cachedHits = com.yawave.app.network.SloplessService.evaluateCachedAiTrackIds(
            tracks = tracks,
            mode = st.sloplessMode,
            thresholdPercent = st.sloplessArtistThreshold,
        )
        if (cachedHits.isNotEmpty()) {
            mergeSloplessAiTrackIds(cachedHits)
        }

        val trackArtistIds = tracks.asSequence()
            .flatMap { it.artistList.asSequence() }
            .map { it.id.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (trackArtistIds.isNotEmpty()) {
            val cachedArtistHits = com.yawave.app.network.SloplessService.evaluateCachedAiArtistIds(
                artistIds = trackArtistIds,
                mode = st.sloplessMode,
                thresholdPercent = st.sloplessArtistThreshold,
            )
            if (cachedArtistHits.isNotEmpty()) {
                mergeSloplessAiArtistIds(cachedArtistHits)
            }
        }

        if (st.offlineMode || !st.networkAvailable) return
        scheduleSloplessListScan()
    }

    private fun normalizeSloplessArtistId(rawArtistId: String): String =
        rawArtistId.removePrefix("artist:").substringBefore('/').substringBefore('?').trim()

    fun observeArtistIdForSlopless(rawArtistId: String) {
        observeArtistIdsForSlopless(listOf(rawArtistId))
    }

    fun observeArtistIdsForSlopless(artistIds: Collection<String>) {
        if (artistIds.isEmpty()) return
        val st = _state.value
        val normalized = ArrayList<String>(artistIds.size)
        for (rawId in artistIds) {
            val id = normalizeSloplessArtistId(rawId)
            if (id.isEmpty()) continue
            normalized.add(id)
            observedSloplessArtistIds.remove(id)
            observedSloplessArtistIds.add(id)
            while (observedSloplessArtistIds.size > 400) {
                val oldestKey = observedSloplessArtistIds.firstOrNull() ?: break
                observedSloplessArtistIds.remove(oldestKey)
            }
        }
        if (!st.sloplessEnabled || normalized.isEmpty()) return

        val cachedHits = com.yawave.app.network.SloplessService.evaluateCachedAiArtistIds(
            artistIds = normalized,
            mode = st.sloplessMode,
            thresholdPercent = st.sloplessArtistThreshold,
        )
        if (cachedHits.isNotEmpty()) {
            mergeSloplessAiArtistIds(cachedHits)
        }

        if (st.sloplessMode == SloplessMode.TrackOnly) return
        var queuedAny = false
        for (id in normalized) {
            if (id !in cachedHits) {
                pendingSloplessArtistIds.add(id)
                while (pendingSloplessArtistIds.size > 200) {
                    val oldest = pendingSloplessArtistIds.firstOrNull() ?: break
                    pendingSloplessArtistIds.remove(oldest)
                }
                queuedAny = true
            }
        }
        if (!queuedAny || st.offlineMode || !st.networkAvailable) return
        scheduleSloplessArtistScan()
    }

    internal fun observeUpcomingQueueForSlopless(queue: List<Track>, currentIndex: Int) {
        if (!_state.value.sloplessEnabled || queue.isEmpty()) return
        val window = upcomingQueueWindowForSlopless(queue, currentIndex)
        if (window.isNotEmpty()) {
            observeTracksForSlopless(window)
        }
    }

    private fun upcomingQueueWindowForSlopless(queue: List<Track>, currentIndex: Int): List<Track> {
        if (queue.isEmpty()) return emptyList()
        val start = (currentIndex.coerceAtLeast(0) - 2).coerceAtLeast(0)
        val endExclusive = (start + 25).coerceAtMost(queue.size)
        return queue.subList(start, endExclusive)
    }

    internal fun refreshSloplessForSettingsChange() {
        sloplessListJob?.cancel()
        sloplessListJob = null
        pendingSloplessTracks.clear()
        sloplessArtistListJob?.cancel()
        sloplessArtistListJob = null
        pendingSloplessArtistIds.clear()
        val st = _state.value
        if (!st.sloplessEnabled) {
            if (st.sloplessAiTrackIds.isNotEmpty() || st.sloplessAiArtistIds.isNotEmpty()) {
                _state.update { it.copy(sloplessAiTrackIds = emptySet(), sloplessAiArtistIds = emptySet()) }
            }
            return
        }
        val allTracks = LinkedHashMap<String, Track>(observedSloplessTracks.size + 26)
        allTracks.putAll(observedSloplessTracks)
        st.player.currentTrack?.let { if (it.id.isNotBlank()) allTracks[it.id.trim()] = it }
        for (track in upcomingQueueWindowForSlopless(st.player.queue, st.player.index)) {
            if (track.id.isNotBlank()) allTracks[track.id.trim()] = track
        }
        val recomputed = com.yawave.app.network.SloplessService.evaluateCachedAiTrackIds(
            tracks = allTracks.values,
            mode = st.sloplessMode,
            thresholdPercent = st.sloplessArtistThreshold,
        )
        val allArtistIds = LinkedHashSet<String>(observedSloplessArtistIds.size + allTracks.size)
        allArtistIds.addAll(observedSloplessArtistIds)
        for (track in allTracks.values) {
            for (artist in track.artistList) {
                val id = artist.id.trim()
                if (id.isNotEmpty()) allArtistIds.add(id)
            }
        }
        val recomputedArtists = com.yawave.app.network.SloplessService.evaluateCachedAiArtistIds(
            artistIds = allArtistIds,
            mode = st.sloplessMode,
            thresholdPercent = st.sloplessArtistThreshold,
        )
        if (recomputed != st.sloplessAiTrackIds || recomputedArtists != st.sloplessAiArtistIds) {
            _state.update { it.copy(sloplessAiTrackIds = recomputed, sloplessAiArtistIds = recomputedArtists) }
        }
        if (allTracks.isNotEmpty()) {
            observeTracksForSlopless(allTracks.values)
        }
        if (observedSloplessArtistIds.isNotEmpty()) {
            observeArtistIdsForSlopless(observedSloplessArtistIds.toList())
        }
    }

    private fun scheduleSloplessListScan() {
        if (sloplessListJob?.isActive == true) return
        sloplessListJob = scope.launch {
            try {
                while (true) {
                    delay(120L)
                    val st = _state.value
                    if (!st.sloplessEnabled || st.offlineMode || !st.networkAvailable) {
                        pendingSloplessTracks.clear()
                        break
                    }
                    if (pendingSloplessTracks.isEmpty()) break
                    val batch = pendingSloplessTracks.values.toList()
                    pendingSloplessTracks.clear()
                    val mode = st.sloplessMode
                    val threshold = st.sloplessArtistThreshold
                    val batchArtistIds = batch.asSequence()
                        .flatMap { it.artistList.asSequence() }
                        .map { it.id.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .toList()
                    fun syncBatchAiArtists() {
                        if (batchArtistIds.isEmpty() || mode == SloplessMode.TrackOnly) return
                        val latest = _state.value
                        if (latest.sloplessEnabled &&
                            latest.sloplessMode == mode &&
                            latest.sloplessArtistThreshold == threshold
                        ) {
                            val detectedArtists = com.yawave.app.network.SloplessService.evaluateCachedAiArtistIds(
                                artistIds = batchArtistIds,
                                mode = mode,
                                thresholdPercent = threshold,
                            )
                            if (detectedArtists.isNotEmpty()) {
                                mergeSloplessAiArtistIds(detectedArtists)
                            }
                        }
                    }
                    try {
                        com.yawave.app.network.SloplessService.checkTracks(
                            tracks = batch,
                            mode = mode,
                            thresholdPercent = threshold,
                            client = sloplessClient ?: com.yawave.app.network.SloplessService.plainClient,
                            maxConcurrency = 4,
                            onAiTracksDetected = { detected ->
                                val latest = _state.value
                                if (latest.sloplessEnabled &&
                                    latest.sloplessMode == mode &&
                                    latest.sloplessArtistThreshold == threshold
                                ) {
                                    mergeSloplessAiTrackIds(detected)
                                    syncBatchAiArtists()
                                }
                            },
                        )
                        syncBatchAiArtists()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                    if (pendingSloplessTracks.isEmpty()) break
                }
            } finally {
                if (sloplessListJob === coroutineContext[Job]) {
                    sloplessListJob = null
                }
            }
        }
    }

    private fun scheduleSloplessArtistScan() {
        if (sloplessArtistListJob?.isActive == true) return
        sloplessArtistListJob = scope.launch {
            try {
                while (true) {
                    delay(120L)
                    val st = _state.value
                    if (!st.sloplessEnabled || st.sloplessMode == SloplessMode.TrackOnly || st.offlineMode || !st.networkAvailable) {
                        pendingSloplessArtistIds.clear()
                        break
                    }
                    if (pendingSloplessArtistIds.isEmpty()) break
                    val batch = pendingSloplessArtistIds.toList()
                    pendingSloplessArtistIds.clear()
                    val mode = st.sloplessMode
                    val threshold = st.sloplessArtistThreshold
                    try {
                        com.yawave.app.network.SloplessService.checkArtists(
                            artistIds = batch,
                            mode = mode,
                            thresholdPercent = threshold,
                            client = sloplessClient ?: com.yawave.app.network.SloplessService.plainClient,
                            maxConcurrency = 4,
                            onAiArtistsDetected = { detected ->
                                val latest = _state.value
                                if (latest.sloplessEnabled &&
                                    latest.sloplessMode == mode &&
                                    latest.sloplessArtistThreshold == threshold
                                ) {
                                    mergeSloplessAiArtistIds(detected)
                                }
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                    if (pendingSloplessArtistIds.isEmpty()) break
                }
            } finally {
                if (sloplessArtistListJob === coroutineContext[Job]) {
                    sloplessArtistListJob = null
                }
            }
        }
    }

    private fun mergeSloplessAiTrackIds(detected: Set<String>) {
        if (detected.isEmpty()) return
        val current = _state.value.sloplessAiTrackIds
        if (current.containsAll(detected)) return
        _state.update { st ->
            if (!st.sloplessEnabled) {
                st
            } else {
                val next = st.sloplessAiTrackIds + detected
                if (next.size == st.sloplessAiTrackIds.size) st else st.copy(sloplessAiTrackIds = next)
            }
        }
    }

    private fun mergeSloplessAiArtistIds(detected: Set<String>) {
        if (detected.isEmpty()) return
        val current = _state.value.sloplessAiArtistIds
        if (current.containsAll(detected)) return
        _state.update { st ->
            if (!st.sloplessEnabled) {
                st
            } else {
                val next = st.sloplessAiArtistIds + detected
                if (next.size == st.sloplessAiArtistIds.size) st else st.copy(sloplessAiArtistIds = next)
            }
        }
    }

    internal fun checkCurrentTrackSlopless() {
        sloplessCheckJob?.cancel()
        sloplessCheckJob = null
        if (_state.value.offlineMode || !_state.value.networkAvailable) return
        val track = _state.value.player.currentTrack ?: return
        checkTrackSlopless(track, playbackGeneration)
    }

    private fun checkTrackSlopless(track: Track, gen: Long) {
        sloplessCheckJob?.cancel()
        sloplessCheckJob = null
        val st = _state.value
        if (!st.sloplessEnabled || st.offlineMode || !st.networkAvailable) return
        val artistIds = track.artistList.map { it.id }.filter { it.isNotBlank() }
        val mode = st.sloplessMode
        val threshold = st.sloplessArtistThreshold

        sloplessCheckJob = scope.launch {
            val isAi = runSuspendCatching {
                com.yawave.app.network.SloplessService.checkTrack(
                    trackId = track.id,
                    artistIds = artistIds,
                    mode = mode,
                    thresholdPercent = threshold,
                    client = sloplessClient ?: com.yawave.app.network.SloplessService.plainClient,
                )
            }.getOrDefault(false)

            if (!isAi) return@launch
            mergeSloplessAiTrackIds(setOf(track.id))

            val cur = _state.value
            if (cur.sloplessEnabled && cur.sloplessBlockEnabled && gen == playbackGeneration) {
                delay(500L)
                val latest = _state.value
                if (latest.sloplessEnabled &&
                    latest.sloplessBlockEnabled &&
                    gen == playbackGeneration &&
                    latest.player.currentTrack?.id == track.id
                ) {
                    showToast(strings.sloplessSkippedToast)
                    nextTrack()
                }
            }
        }
    }

    internal fun isPlausibleOfflineAudioSize(sizeBytes: Long, durationMs: Long): Boolean =
        OfflineMusicStore.isPlausibleAudioFileSize(sizeBytes, durationMs)

    internal fun isOfflineMetaPlausible(meta: OfflineTrackMeta, durationMs: Long): Boolean {
        val effectiveDurationMs = durationMs.takeIf { it > 0L } ?: meta.durationMs
        return isPlausibleOfflineAudioSize(meta.sizeBytes, effectiveDurationMs)
    }

    internal fun hasPlausibleOfflineTrack(track: Track, accountUid: String): Boolean {
        val meta = OfflineMusicStore.trackMeta(track.id, accountUid) ?: return false
        if (!isOfflineMetaPlausible(meta, track.durationMs)) return false
        return OfflineMusicStore.localFilePath(track.id, accountUid) != null
    }

    private fun shouldUseOfflineTrack(trackId: String, st: AppUiState, durationMs: Long = 0L): Boolean {
        val meta = OfflineMusicStore.trackMeta(trackId, st.uid)
        val isOfflineContext = st.offlineMode ||
            !st.networkAvailable ||
            (st.player.isWaveQueue && st.wave.playbackMode == WavePlaybackMode.Offline)
        if (isOfflineContext) {
            if (meta != null && !isOfflineMetaPlausible(meta, durationMs)) return false
            return true
        }
        if (meta == null) return false
        if (!isOfflineMetaPlausible(meta, durationMs)) return false
        val isCachedUncensored = meta.formatLabel.equals("UNCENSORED", ignoreCase = true)
        val isCachedLocal = meta.formatLabel.equals("LOCAL", ignoreCase = true)
        if (!st.uncensoredTracks && isCachedUncensored) return false
        if (st.uncensoredTracks &&
            !isCachedUncensored &&
            !isCachedLocal &&
            com.yawave.app.network.FckCensorService.hasRemoteAudio(trackId, allowWhenDisabled = true)
        ) {
            return false
        }
        return true
    }

    internal fun clearPreloadedNext() {
        preloadNextJob?.cancel()
        preloadNextJob = null
        preloadPendingTrackId = null
        preloadedNext = null
        audioPlayer?.clearPreload()
    }

    internal fun clearNonLocalPreloadedNextIfAny() {
        if (preloadedNext?.isLocal == false || preloadNextJob?.isActive == true) {
            clearPreloadedNext()
        }
    }

    private fun consumeMatchingPreload(trackId: String): PreloadedTrackStream? {
        val hit = preloadedNext ?: return null
        val st = _state.value
        val fresh = currentEpochMillis() - hit.resolvedAtMs < PRELOAD_TTL_MS
        if (!fresh ||
            hit.trackId != trackId ||
            hit.quality != api.quality ||
            hit.uncensoredTracks != st.uncensoredTracks ||
            hit.offlineMode != st.offlineMode
        ) {
            return null
        }
        preloadedNext = null
        preloadNextJob?.cancel()
        preloadNextJob = null
        preloadPendingTrackId = null
        return hit
    }

    internal fun scheduleNextTrackPreload() {
        val st = _state.value
        val p = st.player
        if (released || p.trailerMode || !p.isPlaying || p.currentTrack == null) {
            clearPreloadedNext()
            return
        }
        val nextIdx = computeNextIndex(p, reshuffleOnWrap = false)
        val nextTrack = nextIdx?.let { p.queue.getOrNull(it) }
        if (nextTrack == null || nextTrack.id == p.currentTrack?.id) {
            clearPreloadedNext()
            return
        }
        if (!st.offlineMode &&
            st.networkAvailable &&
            !st.player.trailerMode &&
            isAutoDownloadEnabled(st) &&
            isTrackLiked(nextTrack.id, st.likedTrackIds) &&
            !OfflineMusicStore.isDownloaded(nextTrack.id, st.uid)
        ) {
            enqueueTrackDownload(
                track = nextTrack,
                automatic = true,
                prioritize = false,
                owner = likedAutoDownloadOwner(st),
            )
        }
        val existing = preloadedNext
        if (existing != null &&
            existing.trackId == nextTrack.id &&
            existing.quality == api.quality &&
            existing.uncensoredTracks == st.uncensoredTracks &&
            existing.offlineMode == st.offlineMode &&
            currentEpochMillis() - existing.resolvedAtMs < PRELOAD_TTL_MS
        ) {
            return
        }
        if (preloadNextJob?.isActive == true &&
            preloadPendingTrackId == nextTrack.id &&
            preloadPendingQuality == api.quality &&
            preloadPendingUncensored == st.uncensoredTracks &&
            preloadPendingOffline == st.offlineMode
        ) {
            return
        }
        clearPreloadedNext()
        preloadPendingTrackId = nextTrack.id
        preloadPendingQuality = api.quality
        preloadPendingUncensored = st.uncensoredTracks
        preloadPendingOffline = st.offlineMode
        preloadNextJob = scope.launch {
            delay(250L)
            val curSt = _state.value
            val curP = curSt.player
            if (released || curP.trailerMode || !curP.isPlaying || curP.currentTrack == null) return@launch
            val curNextIdx = computeNextIndex(curP, reshuffleOnWrap = false)
            val curNextTrack = curNextIdx?.let { curP.queue.getOrNull(it) }
            if (curNextTrack?.id != nextTrack.id) return@launch

            val targetQuality = api.quality
            val targetUncensored = curSt.uncensoredTracks
            val targetOffline = curSt.offlineMode

            val localReplacement = com.yawave.app.network.FckCensorService.localReplacementPath(
                nextTrack.id,
                allowWhenDisabled = targetUncensored,
            )
            val resolved: PreloadedTrackStream? = when {
                localReplacement != null -> PreloadedTrackStream(
                    trackId = nextTrack.id,
                    url = localReplacement,
                    formatLabel = "LOCAL",
                    expectFlac = false,
                    isLocal = true,
                    quality = targetQuality,
                    uncensoredTracks = targetUncensored,
                    offlineMode = targetOffline,
                    resolvedAtMs = currentEpochMillis(),
                )
                else -> {
                    val offlinePath = if (shouldUseOfflineTrack(nextTrack.id, curSt, nextTrack.durationMs)) {
                        OfflineMusicStore.localFilePath(nextTrack.id, curSt.uid)
                    } else {
                        null
                    }
                    if (offlinePath != null) {
                        PreloadedTrackStream(
                            trackId = nextTrack.id,
                            url = offlinePath,
                            formatLabel = "OFFLINE",
                            expectFlac = false,
                            isLocal = true,
                            quality = targetQuality,
                            uncensoredTracks = targetUncensored,
                            offlineMode = targetOffline,
                            resolvedAtMs = currentEpochMillis(),
                        )
                    } else if (
                        targetOffline ||
                        !curSt.networkAvailable ||
                        curSt.subscriptionTier != SubscriptionTier.Plus ||
                        api.protectionGuard.isBlocked(RequestClass.BackgroundAuto)
                    ) {
                        null
                    } else {
                        val uncensoredUrls = if (targetUncensored) {
                            runCatching { com.yawave.app.network.FckCensorService.ensureLoaded(api.client, force = true) }
                                .onFailure { if (it is CancellationException) throw it }
                            com.yawave.app.network.FckCensorService.localReplacementPath(
                                nextTrack.id,
                                allowWhenDisabled = true,
                            )?.let(::listOf) ?: com.yawave.app.network.FckCensorService.remoteReplacementUrls(
                                nextTrack.id,
                                allowWhenDisabled = true,
                            )
                        } else {
                            emptyList()
                        }
                        if (uncensoredUrls.isNotEmpty()) {
                            val primary = uncensoredUrls.first()
                            val isHttp = primary.startsWith("https://", ignoreCase = true) ||
                                primary.startsWith("http://", ignoreCase = true)
                            PreloadedTrackStream(
                                trackId = nextTrack.id,
                                url = primary,
                                formatLabel = if (isHttp) "UNCENSORED" else "LOCAL",
                                expectFlac = false,
                                isLocal = !isHttp,
                                quality = targetQuality,
                                uncensoredTracks = targetUncensored,
                                offlineMode = targetOffline,
                                resolvedAtMs = currentEpochMillis(),
                                fallbackUrls = if (isHttp) {
                                    uncensoredUrls.drop(1).filter {
                                        it.startsWith("https://", ignoreCase = true) ||
                                            it.startsWith("http://", ignoreCase = true)
                                    }
                                } else {
                                    emptyList()
                                },
                            )
                        } else {
                            val stream = withTimeoutOrNull(10_000L) { api.streamUrl(nextTrack.id) }?.getOrNull()
                            stream?.let {
                                PreloadedTrackStream(
                                    trackId = nextTrack.id,
                                    url = it.url,
                                    formatLabel = it.format,
                                    expectFlac = it.expectsFlac(),
                                    isLocal = false,
                                    quality = targetQuality,
                                    uncensoredTracks = targetUncensored,
                                    offlineMode = targetOffline,
                                    resolvedAtMs = currentEpochMillis(),
                                )
                            }
                        }
                    }
                }
            }
            if (resolved == null) return@launch
            val latestSt = _state.value
            val latestP = latestSt.player
            if (released || latestP.trailerMode || !latestP.isPlaying || latestP.currentTrack == null) return@launch
            val latestNextIdx = computeNextIndex(latestP, reshuffleOnWrap = false)
            val latestNext = latestNextIdx?.let { latestP.queue.getOrNull(it) }
            if (latestNext?.id != nextTrack.id ||
                latestSt.offlineMode != resolved.offlineMode ||
                latestSt.uncensoredTracks != resolved.uncensoredTracks ||
                api.quality != resolved.quality
            ) {
                return@launch
            }
            preloadedNext = resolved
            preloadPendingTrackId = null
            audioPlayer?.preloadNext(
                url = resolved.url,
                userAgent = api.userAgent(),
                expectFlac = resolved.expectFlac,
                normalizationGainDb = resolveNormalizationGainDbFor(nextTrack),
            )
            recomputeActiveDjPlan()
            scheduleNextTrackAnalysisIfNeeded()
        }
    }

    private fun resolveNormalizationGainDbFor(track: Track?): Float {
        if (track == null) return 0f
        val profile = getCachedTrackProfile(track.id)?.takeIf { it.isFullAnalysis }
        return resolveEffectiveNormalizationGainDb(
            r128I = track.r128I,
            r128Tp = track.r128Tp,
            analyzedLoudnessDb = profile?.integratedDb?.takeIf { it.isFinite() && it < 0f },
            meanRms = profile?.integratedRms?.takeIf { it.isFinite() && it > 0f },
        )
    }

    private fun updateMediaTimeline(
        positionSec: Float = _mediaTimeline.value.positionSec,
        playbackRate: Float = _mediaTimeline.value.playbackRate,
        isBuffering: Boolean = _mediaTimeline.value.isBuffering,
        bumpEpoch: Boolean = false,
    ) {
        val safePos = if (positionSec.isFinite()) positionSec.coerceAtLeast(0f) else 0f
        val safeRate = if (playbackRate.isFinite() && playbackRate > 0f) playbackRate else 1f
        _mediaTimeline.update { prev ->
            val bufferingCleared = prev.isBuffering && !isBuffering
            val rateChanged = kotlin.math.abs(prev.playbackRate - safeRate) >= 0.01f
            val nextEpoch = if (bumpEpoch || bufferingCleared || rateChanged) prev.syncEpoch + 1L else prev.syncEpoch
            if (prev.positionSec == safePos &&
                prev.playbackRate == safeRate &&
                prev.isBuffering == isBuffering &&
                prev.syncEpoch == nextEpoch
            ) {
                prev
            } else {
                MediaTimelineState(
                    positionSec = safePos,
                    playbackRate = safeRate,
                    isBuffering = isBuffering,
                    syncEpoch = nextEpoch,
                )
            }
        }
    }

    private fun getCachedTrackProfile(trackId: String): TrackAudioProfile? =
        trackProfileCache.value[trackId]

    private fun putCachedTrackProfile(profile: TrackAudioProfile) {
        trackProfileCache.update { cur ->
            LinkedHashMap(cur).apply {
                remove(profile.trackId)
                while (size >= MAX_TRACK_PROFILES) {
                    val oldestKey = keys.firstOrNull() ?: break
                    remove(oldestKey)
                }
                put(profile.trackId, profile)
            }
        }
        if (profile.isFullAnalysis) {
            val curTrack = _state.value.player.currentTrack
            if (curTrack != null && curTrack.id == profile.trackId && curTrack.r128I == null) {
                audioPlayer?.setTrackNormalizationGainDb(resolveNormalizationGainDbFor(curTrack))
            }
        }
    }

    private fun metadataProfileFor(track: Track): TrackAudioProfile =
        TrackAudioProfile.fromMetadata(
            trackId = track.id,
            durationSec = (track.durationMs / 1000f).coerceAtLeast(1f),
            energyHint = track.mood?.energy,
            r128I = track.r128I,
            fadeInStartSec = track.fadeInStartSec,
            fadeInStopSec = track.fadeInStopSec,
            fadeOutStartSec = track.fadeOutStartSec,
            fadeOutStopSec = track.fadeOutStopSec,
        )

    private fun cancelTrackAnalysisJobs() {
        currentTrackAnalysisJob?.cancel()
        currentTrackAnalysisJob = null
        currentAnalysisTrackId = null
        nextTrackAnalysisJob?.cancel()
        nextTrackAnalysisJob = null
        nextAnalysisTrackId = null
    }

    private fun updateDjAnalysisInProgress() {
        val inProgress = currentTrackAnalysisJob?.isActive == true || nextTrackAnalysisJob?.isActive == true
        _state.update {
            if (it.djAnalysisInProgress == inProgress) it else it.copy(djAnalysisInProgress = inProgress)
        }
    }

    internal fun syncHostQueueToRoom() {
        if (!syncRoomController.isActiveHost) return
        val st = _state.value
        val p = st.player
        val currentTrack = p.currentTrack
        val upcomingTracks = if (p.queue.isEmpty() || p.index !in p.queue.indices) {
            emptyList()
        } else if (p.shuffle && shuffleOrder.size == p.queue.size) {
            val pos = shuffleOrder.indexOf(p.index)
            if (pos >= 0) {
                shuffleOrder.drop(pos + 1).take(30).mapNotNull { p.queue.getOrNull(it) }
            } else {
                emptyList()
            }
        } else {
            p.queue.drop(p.index + 1).take(30)
        }
        val transitionMode = when {
            st.djMix -> SyncTransitionMode.DJ_MIX
            st.crossfade -> SyncTransitionMode.CROSSFADE
            else -> SyncTransitionMode.NONE
        }
        val crossfadeDurationMs = when (transitionMode) {
            SyncTransitionMode.DJ_MIX -> (st.djSettings.sanitized().durationSec * 1000f).toLong().coerceAtLeast(0L)
            SyncTransitionMode.CROSSFADE -> (st.crossfadeSecs * 1000L).coerceAtLeast(0L)
            SyncTransitionMode.NONE -> 0L
        }
        val transitionStartSec = computeTransitionStartSec(st)
        syncRoomController.onHostQueueChanged(
            currentTrack = currentTrack,
            upcomingTracks = upcomingTracks,
            transitionMode = transitionMode,
            crossfadeDurationMs = crossfadeDurationMs,
            transitionStartSec = transitionStartSec,
            isWaveQueue = p.isWaveQueue,
        )
    }

    internal fun restoreGuestLocalDjSettingsIfNeeded() {
        val saved = savedGuestLocalDjSettings ?: return
        savedGuestLocalDjSettings = null
        val cleanDj = saved.djSettings.sanitized()
        val cleanSecs = saved.crossfadeSecs.coerceIn(1, 10)
        _state.update { cur ->
            cur.copy(
                djMix = saved.djMix,
                djSettings = cleanDj,
                crossfade = saved.crossfade,
                crossfadeSecs = cleanSecs,
            )
        }
        audioPlayer?.setDjSettings(cleanDj, saved.djMix)
        settingsController.syncBeatCaptureEnabled(_state.value)
    }

    internal fun updateGuestLocalDjSettingsIfOverridden(
        transform: (SyncRoomDjSettings) -> SyncRoomDjSettings,
    ): Boolean {
        if (!syncRoomController.isActiveGuest) return false
        val current = savedGuestLocalDjSettings ?: return false
        val updated = transform(current)
        savedGuestLocalDjSettings = updated.copy(
            djSettings = updated.djSettings.sanitized(),
            crossfadeSecs = updated.crossfadeSecs.coerceIn(1, 10),
        )
        return true
    }

    internal fun syncHostDjSettingsToRoom() {
        if (syncRoomController.isActiveGuest || savedGuestLocalDjSettings != null) return
        val st = _state.value
        syncRoomController.setHostDjSettings(
            SyncRoomDjSettings(
                djMix = st.djMix,
                djSettings = st.djSettings.sanitized(),
                crossfade = st.crossfade,
                crossfadeSecs = st.crossfadeSecs.coerceIn(1, 10),
            ),
        )
    }

    internal fun onDjSettingsChanged() {
        syncHostDjSettingsToRoom()
        val st = _state.value
        if (!st.djMix || st.djSettings.engineVersion != DjEngineVersion.V2) {
            cancelTrackAnalysisJobs()
            _state.update { it.copy(activeDjPlan = null, djAnalysisInProgress = false) }
            syncHostQueueToRoom()
            return
        }
        if (st.djSettings.requiresFullTrackAnalysis()) {
            scheduleCurrentTrackAnalysisIfNeeded()
            scheduleNextTrackAnalysisIfNeeded()
        } else {
            cancelTrackAnalysisJobs()
        }
        recomputeActiveDjPlan()
        syncHostQueueToRoom()
    }

    private fun scheduleCurrentTrackAnalysisIfNeeded() {
        val st = _state.value
        if (released || !st.djMix || !st.djSettings.requiresFullTrackAnalysis()) return
        val p = st.player
        if (p.trailerMode) return
        val current = p.currentTrack ?: return
        if (current.isNonMusic()) return
        if (getCachedTrackProfile(current.id)?.isFullAnalysis == true) return
        val resolvedUrl = currentTrackResolvedUrl?.takeIf { it.first == current.id }?.second ?: return
        if (currentTrackAnalysisJob?.isActive == true && currentAnalysisTrackId == current.id) return

        currentTrackAnalysisJob?.cancel()
        currentAnalysisTrackId = current.id
        val durSec = (current.durationMs / 1000f).coerceAtLeast(1f)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val waitMs = (crossfadeActiveUntilMs - currentEpochMillis()).coerceIn(0L, 35_000L)
                if (waitMs > 0L) delay(waitMs)
                val baseProfile = PlatformTrackAnalyzer.analyzeTrack(
                    trackId = current.id,
                    urlOrPath = resolvedUrl,
                    userAgent = api.userAgent(),
                    durationHintSec = durSec,
                )
                if (baseProfile != null) {
                    val finalProfile = if (!_state.value.aiDisabledByLightMode && _state.value.djAiAnalysisEnabled && AiDjTrackAnalyzer.isReady()) {
                        try {
                            val aiResult = AiDjTrackAnalyzer.loadCached(current.id)
                                ?: AiDjTrackAnalyzer.analyzeTrack(
                                    trackId = current.id,
                                    urlOrPath = resolvedUrl,
                                    userAgent = api.userAgent(),
                                )
                            if (aiResult != null) AiDjTrackAnalyzer.mergeIntoProfile(baseProfile, aiResult) else baseProfile
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            baseProfile
                        }
                    } else {
                        baseProfile
                    }
                    putCachedTrackProfile(finalProfile)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Non-fatal: metadata profile remains available for planning.
            } finally {
                if (currentTrackAnalysisJob === coroutineContext[Job]) {
                    currentTrackAnalysisJob = null
                    currentAnalysisTrackId = null
                }
                if (!released) {
                    recomputeActiveDjPlan()
                }
            }
        }
        currentTrackAnalysisJob = job
        job.start()
        updateDjAnalysisInProgress()
    }

    internal fun scheduleNextTrackAnalysisIfNeeded() {
        val st = _state.value
        if (released || !st.djMix || !st.djSettings.requiresFullTrackAnalysis()) return
        val p = st.player
        if (p.trailerMode || p.repeatMode == RepeatMode.One) {
            nextTrackAnalysisJob?.cancel()
            nextTrackAnalysisJob = null
            nextAnalysisTrackId = null
            updateDjAnalysisInProgress()
            return
        }
        val nextIdx = computeNextIndex(p, reshuffleOnWrap = false)
        val nextTrack = nextIdx?.let { p.queue.getOrNull(it) }
        if (nextTrack == null || nextTrack.id == p.currentTrack?.id || nextTrack.isNonMusic()) {
            nextTrackAnalysisJob?.cancel()
            nextTrackAnalysisJob = null
            nextAnalysisTrackId = null
            updateDjAnalysisInProgress()
            return
        }
        if (nextAnalysisTrackId != null && nextAnalysisTrackId != nextTrack.id) {
            nextTrackAnalysisJob?.cancel()
            nextTrackAnalysisJob = null
            nextAnalysisTrackId = null
            updateDjAnalysisInProgress()
        }
        if (getCachedTrackProfile(nextTrack.id)?.isFullAnalysis == true) return
        val resolvedUrl = preloadedNext?.takeIf { it.trackId == nextTrack.id }?.url
            ?: com.yawave.app.network.FckCensorService.localReplacementPath(
                nextTrack.id,
                allowWhenDisabled = st.uncensoredTracks,
            )
            ?: (if (shouldUseOfflineTrack(nextTrack.id, st, nextTrack.durationMs)) OfflineMusicStore.localFilePath(nextTrack.id, st.uid) else null)
            ?: return
        if (nextTrackAnalysisJob?.isActive == true && nextAnalysisTrackId == nextTrack.id) return

        nextTrackAnalysisJob?.cancel()
        nextAnalysisTrackId = nextTrack.id
        val durSec = (nextTrack.durationMs / 1000f).coerceAtLeast(1f)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val waitMs = (crossfadeActiveUntilMs - currentEpochMillis()).coerceIn(0L, 35_000L)
                if (waitMs > 0L) delay(waitMs)
                val baseProfile = PlatformTrackAnalyzer.analyzeTrack(
                    trackId = nextTrack.id,
                    urlOrPath = resolvedUrl,
                    userAgent = api.userAgent(),
                    durationHintSec = durSec,
                )
                if (baseProfile != null) {
                    val finalProfile = if (!_state.value.aiDisabledByLightMode && _state.value.djAiAnalysisEnabled && AiDjTrackAnalyzer.isReady()) {
                        try {
                            val aiResult = AiDjTrackAnalyzer.loadCached(nextTrack.id)
                                ?: AiDjTrackAnalyzer.analyzeTrack(
                                    trackId = nextTrack.id,
                                    urlOrPath = resolvedUrl,
                                    userAgent = api.userAgent(),
                                )
                            if (aiResult != null) AiDjTrackAnalyzer.mergeIntoProfile(baseProfile, aiResult) else baseProfile
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            baseProfile
                        }
                    } else {
                        baseProfile
                    }
                    putCachedTrackProfile(finalProfile)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Non-fatal: metadata profile remains available for planning.
            } finally {
                if (nextTrackAnalysisJob === coroutineContext[Job]) {
                    nextTrackAnalysisJob = null
                    nextAnalysisTrackId = null
                }
                if (!released) {
                    recomputeActiveDjPlan()
                }
            }
        }
        nextTrackAnalysisJob = job
        job.start()
        updateDjAnalysisInProgress()
    }

    internal fun recomputeActiveDjPlan() {
        val st = _state.value
        val p = st.player
        val inProgress = currentTrackAnalysisJob?.isActive == true || nextTrackAnalysisJob?.isActive == true
        val dj = st.djSettings.sanitized()
        val currentTrack = p.currentTrack
        val nextTrack = if (!p.trailerMode && p.repeatMode != RepeatMode.One) {
            computeNextIndex(p, reshuffleOnWrap = false)?.let { p.queue.getOrNull(it) }
        } else {
            null
        }?.takeIf { it.id != currentTrack?.id }

        val plan = if (st.djMix &&
            dj.engineVersion == DjEngineVersion.V2 &&
            dj.v2Mode == DjV2Mode.Auto &&
            !p.trailerMode &&
            p.repeatMode != RepeatMode.One &&
            currentTrack != null &&
            !currentTrack.isNonMusic() &&
            nextTrack != null
        ) {
            val curProfile = getCachedTrackProfile(currentTrack.id) ?: metadataProfileFor(currentTrack)
            val nextProfile = getCachedTrackProfile(nextTrack.id) ?: metadataProfileFor(nextTrack)
            AutoDjPlanner.plan(curProfile, nextProfile, dj)
        } else {
            null
        }

        var planChanged = false
        _state.update {
            planChanged = it.activeDjPlan != plan
            if (!planChanged && it.djAnalysisInProgress == inProgress) {
                it
            } else {
                it.copy(activeDjPlan = plan, djAnalysisInProgress = inProgress)
            }
        }
        if (planChanged && syncRoomController.isActiveHost) {
            syncHostQueueToRoom()
        }
    }

    private fun crossfadeToPlayer(
        player: AudioPlayer,
        url: String,
        expectFlac: Boolean,
        crossfadeSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float? = null,
        incomingGainTrim: Float? = null,
        normalizationGainDb: Float = 0f,
    ) {
        if (djMode) {
            val effectiveGainTrim = if (_state.value.normalizeVolume) 1.0f else incomingGainTrim
            player.crossfadeTo(
                url = url,
                userAgent = api.userAgent(),
                expectFlac = expectFlac,
                durationSec = crossfadeSec,
                djMode = true,
                djSettings = djSettings,
                seekToSec = seekToSec,
                outgoingBpm = outgoingBpm,
                incomingBpm = incomingBpm,
                incomingGainTrim = effectiveGainTrim,
                normalizationGainDb = normalizationGainDb,
            )
        } else {
            player.crossfadeTo(
                url = url,
                userAgent = api.userAgent(),
                expectFlac = expectFlac,
                durationSec = crossfadeSec,
                djMode = false,
                normalizationGainDb = normalizationGainDb,
            )
        }
    }

    internal fun clearMixVisual() {
        mixVisualClearJob?.cancel()
        mixVisualClearJob = null
        mixVisualNextColorJob?.cancel()
        mixVisualNextColorJob = null
        mixVisualGen++
        if (_state.value.activeMixVisual != null) {
            _state.update { it.copy(activeMixVisual = null) }
        }
    }

    private fun maybeStartMixVisualLeadIn(
        outgoingTrack: Track,
        incomingTrack: Track,
        timeUntilMixSec: Float,
        crossfadeSec: Float,
        isDjMix: Boolean,
        djStyle: DjTransitionStyle? = null,
    ) {
        val st = _state.value
        if (!st.mixTransitionAnimation || !st.player.isPlaying || crossfadeSec <= 0f) return
        val existing = st.activeMixVisual
        if (timeUntilMixSec in 0.05f..MIX_VISUAL_LEAD_IN_SEC) {
            if (existing != null &&
                existing.isLeadIn &&
                existing.outgoingTrackId == outgoingTrack.id &&
                existing.incomingTrackId == incomingTrack.id
            ) {
                return
            }
            mixVisualClearJob?.cancel()
            mixVisualClearJob = null
            mixVisualNextColorJob?.cancel()
            mixVisualNextColorJob = null
            val gen = ++mixVisualGen
            val totalDurationMs = ((timeUntilMixSec + crossfadeSec) * 1000f).toLong().coerceAtLeast(1200L)
            val visual = ActiveMixVisual(
                id = gen,
                outgoingColor = outgoingTrack.color,
                incomingColor = incomingTrack.color,
                startedAtMs = currentEpochMillis(),
                durationMs = totalDurationMs,
                isDjMix = isDjMix,
                outgoingTrackId = outgoingTrack.id,
                incomingTrackId = incomingTrack.id,
                isLeadIn = true,
                djStyle = djStyle,
            )
            _state.update { it.copy(activeMixVisual = visual) }
            mixVisualClearJob = scope.launch {
                delay(totalDurationMs + 500L)
                _state.update { s ->
                    if (s.activeMixVisual?.id == gen) s.copy(activeMixVisual = null) else s
                }
            }
            if (incomingTrack.color == null &&
                !incomingTrack.cover.isNullOrBlank() &&
                !st.offlineMode &&
                st.networkAvailable
            ) {
                val url = incomingTrack.coverUrl(50)
                if (url != null) {
                    mixVisualNextColorJob = scope.launch {
                        val rgb = CoverColorSampler.sample(api.client, url) ?: return@launch
                        _state.update { s ->
                            val updatedQueue = s.player.queue.map { q ->
                                if (q.id == incomingTrack.id && q.color == null) q.copy(color = rgb) else q
                            }
                            val updatedMix = s.activeMixVisual?.let { mix ->
                                if (mix.id == gen && mix.incomingColor == null) mix.copy(incomingColor = rgb) else mix
                            }
                            s.copy(
                                player = s.player.copy(queue = updatedQueue),
                                activeMixVisual = updatedMix,
                            )
                        }
                    }
                }
            }
        } else if (existing != null &&
            existing.isLeadIn &&
            existing.outgoingTrackId == outgoingTrack.id &&
            timeUntilMixSec > MIX_VISUAL_LEAD_IN_SEC + 1.0f
        ) {
            clearMixVisual()
        }
    }

    private fun startMixVisual(
        outgoingColor: RgbColor?,
        incomingColor: RgbColor?,
        crossfadeSec: Float,
        isDjMix: Boolean,
        outgoingTrackId: String = "",
        incomingTrackId: String = "",
        allowWhileStarting: Boolean = false,
        djStyle: DjTransitionStyle? = null,
        restartMixVisual: Boolean = false,
    ) {
        mixVisualClearJob?.cancel()
        mixVisualClearJob = null
        mixVisualNextColorJob?.cancel()
        mixVisualNextColorJob = null
        val st = _state.value
        if (crossfadeSec <= 0f || !st.mixTransitionAnimation || (!st.player.isPlaying && !allowWhileStarting)) {
            if (st.activeMixVisual != null) {
                mixVisualGen++
                _state.update { it.copy(activeMixVisual = null) }
            }
            return
        }
        val crossfadeDurationMs = (crossfadeSec * 1000f).toLong().coerceAtLeast(800L)
        val nowMs = currentEpochMillis()
        val existing = st.activeMixVisual
        val continued = if (!restartMixVisual &&
            existing != null &&
            existing.isLeadIn &&
            outgoingTrackId.isNotEmpty() &&
            existing.outgoingTrackId == outgoingTrackId &&
            existing.incomingTrackId == incomingTrackId
        ) {
            val elapsedMs = (nowMs - existing.startedAtMs).coerceAtLeast(0L)
            existing.copy(
                outgoingColor = existing.outgoingColor ?: outgoingColor,
                incomingColor = incomingColor ?: existing.incomingColor,
                durationMs = elapsedMs + crossfadeDurationMs,
                isDjMix = isDjMix,
                isLeadIn = false,
                djStyle = djStyle ?: existing.djStyle,
                crossfadeStartedAtMs = nowMs,
                crossfadeDurationMs = crossfadeDurationMs,
            )
        } else {
            val gen = ++mixVisualGen
            ActiveMixVisual(
                id = gen,
                outgoingColor = outgoingColor,
                incomingColor = incomingColor,
                startedAtMs = nowMs,
                durationMs = crossfadeDurationMs,
                isDjMix = isDjMix,
                outgoingTrackId = outgoingTrackId,
                incomingTrackId = incomingTrackId,
                isLeadIn = false,
                djStyle = djStyle,
                crossfadeStartedAtMs = nowMs,
                crossfadeDurationMs = crossfadeDurationMs,
            )
        }
        val activeId = continued.id
        _state.update { it.copy(activeMixVisual = continued) }
        mixVisualClearJob = scope.launch {
            delay(crossfadeDurationMs + 150L)
            _state.update { s ->
                if (s.activeMixVisual?.id == activeId) s.copy(activeMixVisual = null) else s
            }
        }
    }

    internal fun startTrackPlayback(
        track: Track,
        startPositionSec: Float = 0f,
        crossfadeSec: Float = 0f,
        djMode: Boolean = false,
        djSettings: DjMixSettings = DjMixSettings(),
        seekToSec: Float = 0f,
        outgoingBpm: Float? = null,
        incomingBpm: Float? = null,
        incomingGainTrim: Float? = null,
        preservePlayState: Boolean = false,
        preserveFeedbackState: Boolean = false,
        outgoingColor: RgbColor? = null,
        outgoingTrackId: String = "",
        restartMixVisual: Boolean = false,
    ) {
        if (!waveController.validateOfflineSelection(track)) {
            clearPreloadedNext()
            return
        }
        if (!preserveFeedbackState) {
            listenedMs = 0L
            listeningSince = null
        }
        playbackWatchdog?.cancel()
        expectedAudioInstance = 0L
        val previousGen = playbackGeneration
        val gen = ++playbackGeneration
        if (preserveFeedbackState && startedFeedbackGeneration == previousGen) {
            startedFeedbackGeneration = gen
        }
        if (preserveFeedbackState && terminalFeedbackGeneration == previousGen) {
            terminalFeedbackGeneration = gen
        }
        trackEndedHandledForGen = -1L
        crossfadeTriggeredForGen = -1L
        djMixOutBypassedForGen = -1L
        trailerLimitHandledForGen = -1L
        preloadedTriggeredForGen = -1L
        if (currentTrackResolvedUrl?.first != track.id) {
            currentTrackResolvedUrl = null
        }
        if (currentAnalysisTrackId != track.id) {
            currentTrackAnalysisJob?.cancel()
            currentTrackAnalysisJob = null
            currentAnalysisTrackId = null
        }
        if (lyricsAlignTrackId != track.id) {
            lyricsAlignJob?.cancel()
            lyricsAlignJob = null
            lyricsAlignTrackId = null
            _state.update { st ->
                if (!st.player.lyricsAligning && st.player.lyricsAlignError == null) st
                else st.copy(
                    player = st.player.copy(
                        lyricsAligning = false,
                        lyricsAlignProgress = 0f,
                        lyricsAlignError = null,
                    ),
                )
            }
        }
        karaokeSeparateJob?.cancel()
        karaokeSeparateJob = null
        karaokeSeparateTrackId = null
        audioPlayer?.setKaraokeStem(null, 1f)
        _state.update { st ->
            if (!st.karaokeSeparating && st.karaokeError == null && st.karaokeReadyTrackId == null) {
                st
            } else {
                st.copy(
                    karaokeSeparating = false,
                    karaokeProgress = 0f,
                    karaokeError = null,
                    karaokeReadyTrackId = null,
                )
            }
        }
        val curPlayerForPlan = _state.value.player
        val upcomingNextIdForPlan = if (!curPlayerForPlan.trailerMode && curPlayerForPlan.repeatMode != RepeatMode.One) {
            computeNextIndex(curPlayerForPlan, reshuffleOnWrap = false)?.let { curPlayerForPlan.queue.getOrNull(it)?.id }
        } else {
            null
        }
        if (nextAnalysisTrackId != upcomingNextIdForPlan) {
            nextTrackAnalysisJob?.cancel()
            nextTrackAnalysisJob = null
            nextAnalysisTrackId = null
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        if (startPositionSec > 0f) {
            val latestSt = _state.value
            val bypassMixOutSec = activePlannedMixOutSec(latestSt, latestSt.player, track)
            if (bypassMixOutSec != null && startPositionSec >= bypassMixOutSec - 0.5f) {
                djMixOutBypassedForGen = gen
            }
        }
        currentStreamExpectsFlac = false
        flacFallbackAttemptedForGen = -1L
        bufferingStartedAtMs = 0L
        remainingUncensoredUrls.clear()
        activeUncensoredUrl = null
        pendingSeekSec = startPositionSec.takeIf { it > 0f }
        streamLoadJob?.cancel()
        val switchNowMs = currentEpochMillis()
        val isRapidTrackSwitch = lastSwitchedTrackId != null &&
            lastSwitchedTrackId != track.id &&
            (switchNowMs - lastTrackSwitchAtMs) in 0L..800L
        lastTrackSwitchAtMs = switchNowMs
        lastSwitchedTrackId = track.id
        val preloadHit = consumeMatchingPreload(track.id)
        if (preloadHit == null && !preserveFeedbackState) {
            clearPreloadedNext()
        }
        if (crossfadeSec <= 0f) {
            crossfadeActiveUntilMs = 0L
            clearMixVisual()
            DjTelemetryBus.resetTrack()
            if (preloadHit == null) {
                val player = audioPlayer
                val currentAudioStatus = player?.state?.value?.status
                if (currentAudioStatus == PlaybackStatus.Playing || currentAudioStatus == PlaybackStatus.Loading) {
                    player.pause()
                }
            }
            releasePlaybackFiles()
        } else {
            crossfadeActiveUntilMs = if (_state.value.player.isPlaying) {
                currentEpochMillis() + (crossfadeSec * 1000f).toLong() + 300L
            } else {
                0L
            }
            startMixVisual(
                outgoingColor = outgoingColor,
                incomingColor = track.color,
                crossfadeSec = crossfadeSec,
                isDjMix = djMode,
                outgoingTrackId = outgoingTrackId,
                incomingTrackId = track.id,
                djStyle = djSettings.transitionStyle.takeIf { djMode && djSettings.engineVersion == DjEngineVersion.V2 },
                restartMixVisual = restartMixVisual,
            )
            activePlaybackFile?.let(outgoingPlaybackFiles::add)
            activePlaybackFile = null
            playbackFileReleaseJob?.cancel()
            playbackFileReleaseJob = scope.launch {
                delay((crossfadeSec * 1000).toLong() + 1000L)
                val toRelease = outgoingPlaybackFiles.toList()
                outgoingPlaybackFiles.clear()
                if (toRelease.isNotEmpty()) {
                    withContext(ioDispatcher) {
                        toRelease.forEach(OfflineMusicStore::releaseTrack)
                    }
                }
            }
        }
        lastPlayedAtMs = currentEpochMillis()
        lastPeriodicPersistAtMs = lastPlayedAtMs
        persistSettingsDebounced()
        if (audioPlayer == null && (!preservePlayState || _state.value.player.isPlaying)) {
            startTicker()
        }
        if (!preserveFeedbackState) {
            checkTrackSlopless(track, gen)
        }
        armPlaybackWatchdog()
        streamLoadJob = scope.launch {
            suspend fun activate(
                url: String,
                localFilePath: String?,
                extension: String,
                formatLabel: String,
                expectFlac: Boolean = false,
            ) = activateResolvedPlaybackSource(
                track = track,
                url = url,
                localFilePath = localFilePath,
                extension = extension,
                formatLabel = formatLabel,
                expectFlac = expectFlac,
                crossfadeSec = crossfadeSec,
                djMode = djMode,
                djSettings = djSettings,
                seekToSec = seekToSec,
                outgoingBpm = outgoingBpm,
                incomingBpm = incomingBpm,
                incomingGainTrim = incomingGainTrim,
                gen = gen,
            )

            val stForAutoDl = _state.value
            val shouldCheckAutoDl = !stForAutoDl.offlineMode &&
                stForAutoDl.networkAvailable &&
                !stForAutoDl.player.trailerMode &&
                isAutoDownloadEnabled(stForAutoDl) &&
                isTrackLiked(track.id, stForAutoDl.likedTrackIds)
            val stForOffline = _state.value
            val useOffline = shouldUseOfflineTrack(track.id, stForOffline, track.durationMs)

            // Fast-path: when a matching preload is already warm (either a local replacement or
            // an HTTP stream while not switching to offline mode), activate it immediately without
            // stalling playback on synchronous disk lookups. Run liked-track auto-download check
            // asynchronously in the background.
            if (preloadHit != null && (!preloadHit.isLocal && !stForOffline.offlineMode && !useOffline || preloadHit.formatLabel == "LOCAL")) {
                if (shouldCheckAutoDl) {
                    scope.launch {
                        val needsAutoDownload = withContext(ioDispatcher) {
                            !OfflineMusicStore.isDownloaded(track.id, stForAutoDl.uid)
                        }
                        if (needsAutoDownload && !released) {
                            enqueueTrackDownload(
                                track = track,
                                automatic = true,
                                prioritize = true,
                                owner = likedAutoDownloadOwner(stForAutoDl),
                            )
                        }
                    }
                }
                if (preloadHit.formatLabel == "LOCAL") {
                    activate(
                        url = preloadHit.url,
                        localFilePath = preloadHit.url,
                        extension = preloadHit.url.substringAfterLast('.', "mp3"),
                        formatLabel = "LOCAL",
                    )
                    return@launch
                }
                currentStreamExpectsFlac = preloadHit.expectFlac
                if (preloadHit.formatLabel == "UNCENSORED") {
                    activeUncensoredUrl = preloadHit.url
                    remainingUncensoredUrls.addAll(preloadHit.fallbackUrls)
                }
                activate(
                    url = preloadHit.url,
                    localFilePath = null,
                    extension = if (preloadHit.expectFlac) "flac" else "mp3",
                    formatLabel = preloadHit.formatLabel,
                    expectFlac = preloadHit.expectFlac,
                )
                return@launch
            }

            var acquiredLocalPath: String? = null
            var poisonedOfflineRemoved = false
            val localLookup = try {
                withContext(ioDispatcher) {
                    val cachedMeta = OfflineMusicStore.trackMeta(track.id, stForOffline.uid)
                    if (cachedMeta != null && !isOfflineMetaPlausible(cachedMeta, track.durationMs)) {
                        if (OfflineMusicStore.removeTrack(track.id, stForOffline.uid)) {
                            poisonedOfflineRemoved = true
                        }
                    }
                    val needsAutoDownload = shouldCheckAutoDl &&
                        !OfflineMusicStore.isDownloaded(track.id, stForAutoDl.uid)
                    val replacementPath = com.yawave.app.network.FckCensorService.localReplacementPath(
                        track.id,
                        allowWhenDisabled = stForOffline.uncensoredTracks,
                    )
                    if (replacementPath != null) {
                        Triple(needsAutoDownload, replacementPath, null as Pair<String, String>?)
                    } else if (useOffline && !poisonedOfflineRemoved) {
                        val acquired = OfflineMusicStore.acquireTrack(track.id, stForOffline.uid)
                        if (acquired != null) {
                            acquiredLocalPath = acquired
                            val ext = OfflineMusicStore.trackMeta(track.id, stForOffline.uid)
                                ?.fileName
                                ?.substringAfterLast('.', "")
                                ?.takeIf { it.isNotBlank() }
                                ?: acquired.substringAfterLast('.', "mp3")
                            Triple(needsAutoDownload, null as String?, acquired to ext)
                        } else {
                            Triple(needsAutoDownload, null as String?, null as Pair<String, String>?)
                        }
                    } else {
                        Triple(needsAutoDownload, null as String?, null as Pair<String, String>?)
                    }
                }
            } catch (ce: CancellationException) {
                acquiredLocalPath?.let { p ->
                    if (activePlaybackFile != p) {
                        withContext(NonCancellable + ioDispatcher) {
                            OfflineMusicStore.releaseTrack(p)
                        }
                    }
                }
                throw ce
            }
            if (poisonedOfflineRemoved && !released && _state.value.uid == stForOffline.uid) {
                refreshOfflineDownloads()
            }
            if (gen != playbackGeneration) {
                localLookup.third?.first?.let { stalePath ->
                    scope.launch(ioDispatcher) { OfflineMusicStore.releaseTrack(stalePath) }
                }
                return@launch
            }
            if (localLookup.first) {
                enqueueTrackDownload(
                    track = track,
                    automatic = true,
                    prioritize = true,
                    owner = likedAutoDownloadOwner(stForAutoDl),
                )
            }
            val localReplacementPath = localLookup.second
            if (localReplacementPath != null) {
                if (preloadHit != null && !preloadHit.isLocal) {
                    audioPlayer?.clearPreload()
                }
                activate(
                    url = localReplacementPath,
                    localFilePath = localReplacementPath,
                    extension = localReplacementPath.substringAfterLast('.', "mp3"),
                    formatLabel = "LOCAL",
                )
                return@launch
            }
            val offlineHit = localLookup.third
            if (offlineHit != null) {
                val (offlinePath, offlineExt) = offlineHit
                if (preloadHit != null && !preloadHit.isLocal) {
                    audioPlayer?.clearPreload()
                }
                activePlaybackFile = offlinePath
                activate(
                    url = offlinePath,
                    localFilePath = offlinePath,
                    extension = offlineExt,
                    formatLabel = "OFFLINE",
                )
                return@launch
            }
            if (_state.value.offlineMode) {
                audioPlayer?.clearPreload()
                if (waveController.playbackUnavailable(track)) return@launch
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { it.copy(player = it.player.copy(isPlaying = false, formatLabel = "")) }
                }
                audioPlayer?.stop()
                DjTelemetryBus.resetTrack()
                showToast(strings.loadingError)
                return@launch
            }
            if (preloadHit != null && !preloadHit.isLocal) {
                currentStreamExpectsFlac = preloadHit.expectFlac
                if (preloadHit.formatLabel == "UNCENSORED") {
                    activeUncensoredUrl = preloadHit.url
                    remainingUncensoredUrls.addAll(preloadHit.fallbackUrls)
                }
                activate(
                    url = preloadHit.url,
                    localFilePath = null,
                    extension = if (preloadHit.expectFlac) "flac" else "mp3",
                    formatLabel = preloadHit.formatLabel,
                    expectFlac = preloadHit.expectFlac,
                )
                return@launch
            }
            val uncensoredUrls = if (_state.value.uncensoredTracks) {
                runCatching {
                    withTimeoutOrNull(2_500L) {
                        com.yawave.app.network.FckCensorService.ensureLoaded(api.client, force = true)
                    }
                }.onFailure { if (it is CancellationException) throw it }
                com.yawave.app.network.FckCensorService.localReplacementPath(
                    track.id,
                    allowWhenDisabled = true,
                )?.let(::listOf) ?: com.yawave.app.network.FckCensorService.remoteReplacementUrls(
                    track.id,
                    allowWhenDisabled = true,
                )
            } else {
                emptyList()
            }
            if (gen != playbackGeneration) return@launch

            if (uncensoredUrls.isNotEmpty()) {
                val primaryUrl = uncensoredUrls.first()
                val isHttp = primaryUrl.startsWith("https://", ignoreCase = true) ||
                    primaryUrl.startsWith("http://", ignoreCase = true)
                if (isHttp) {
                    activeUncensoredUrl = primaryUrl
                    remainingUncensoredUrls.addAll(
                        uncensoredUrls.drop(1).filter {
                            it.startsWith("https://", ignoreCase = true) ||
                                it.startsWith("http://", ignoreCase = true)
                        },
                    )
                }
                activate(
                    url = primaryUrl,
                    localFilePath = if (isHttp) null else primaryUrl,
                    extension = if (isHttp) "mp3" else primaryUrl.substringAfterLast('.', "mp3"),
                    formatLabel = if (isHttp) "UNCENSORED" else "LOCAL",
                )
                return@launch
            }

            if (isRapidTrackSwitch && !isTestScope) {
                delay(120L)
                if (gen != playbackGeneration) return@launch
            }
            val streamResult = withTimeoutOrNull(10_000L) { api.streamUrl(track.id) }
                ?: Result.failure(IllegalStateException(strings.audioLoadFailed))
            streamResult.onSuccess { stream ->
                if (gen != playbackGeneration) return@onSuccess
                val expectsFlac = stream.expectsFlac()
                currentStreamExpectsFlac = expectsFlac
                activate(
                    url = stream.url,
                    localFilePath = null,
                    extension = if (expectsFlac) "flac" else "mp3",
                    formatLabel = stream.format,
                    expectFlac = expectsFlac,
                )
            }.onFailure { err ->
                if (gen != playbackGeneration) return@onFailure
                if (!_state.value.player.isPlaying) return@onFailure
                if (waveController.playbackUnavailable(track, err)) return@onFailure
                val stOnFailure = _state.value
                val isOfflineContext = stOnFailure.offlineMode ||
                    !stOnFailure.networkAvailable ||
                    (stOnFailure.player.isWaveQueue && stOnFailure.wave.playbackMode == WavePlaybackMode.Offline)
                var acquiredFallbackPath: String? = null
                var poisonedFallbackRemoved = false
                val fallbackOffline = try {
                    withContext(ioDispatcher) {
                        val meta = OfflineMusicStore.trackMeta(track.id, stOnFailure.uid)
                        val skipCachedUncensored = !isOfflineContext &&
                            !stOnFailure.uncensoredTracks &&
                            meta?.formatLabel.equals("UNCENSORED", ignoreCase = true)
                        if (meta != null && !isOfflineMetaPlausible(meta, track.durationMs)) {
                            if (OfflineMusicStore.removeTrack(track.id, stOnFailure.uid)) {
                                poisonedFallbackRemoved = true
                            }
                            null
                        } else if (skipCachedUncensored) {
                            null
                        } else {
                            val path = OfflineMusicStore.acquireTrack(track.id, stOnFailure.uid)
                            path?.let {
                                acquiredFallbackPath = it
                                val ext = meta?.fileName
                                    ?.substringAfterLast('.', "")
                                    ?.takeIf { s -> s.isNotBlank() }
                                    ?: it.substringAfterLast('.', "mp3")
                                it to ext
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    acquiredFallbackPath?.let { p ->
                        if (activePlaybackFile != p) {
                            withContext(NonCancellable + ioDispatcher) {
                                OfflineMusicStore.releaseTrack(p)
                            }
                        }
                    }
                    throw ce
                }
                if (poisonedFallbackRemoved && !released && _state.value.uid == stOnFailure.uid) {
                    refreshOfflineDownloads()
                }
                if (gen != playbackGeneration) {
                    fallbackOffline?.first?.let { stalePath ->
                        scope.launch(ioDispatcher) { OfflineMusicStore.releaseTrack(stalePath) }
                    }
                    return@onFailure
                }
                if (fallbackOffline != null) {
                    val (offlinePath, offlineExt) = fallbackOffline
                    activePlaybackFile = offlinePath
                    activate(
                        url = offlinePath,
                        localFilePath = offlinePath,
                        extension = offlineExt,
                        formatLabel = "OFFLINE",
                    )
                    return@onFailure
                }
                if (err is ApiProtectionException) {
                    audioPlayer?.stop()
                    _state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    showToast(localizedProtectionMessage(err))
                } else if (audioPlayer != null) {
                    audioPlayer.stop()
                    _state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    showToast(err.message ?: strings.audioLoadFailed)
                }
            }
        }
    }

    private suspend fun activateResolvedPlaybackSource(
        track: Track,
        url: String,
        localFilePath: String?,
        extension: String,
        formatLabel: String,
        expectFlac: Boolean,
        crossfadeSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
        gen: Long,
    ) {
        if (gen == playbackGeneration) {
            currentTrackResolvedUrl = track.id to url
            scheduleCurrentTrackAnalysisIfNeeded()
            maybeAutoSyncCurrentTrackLyrics()
        }
        if (_state.value.player.currentTrack?.id == track.id) {
            _state.update { it.copy(player = it.player.copy(formatLabel = formatLabel)) }
        }
        loadOrMirrorHostTrack(
            track = track,
            url = url,
            localFilePath = localFilePath,
            extension = extension,
            expectFlac = expectFlac,
            crossfadeSec = crossfadeSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
            gen = gen,
        )
        if (gen == playbackGeneration && _state.value.karaokeActive) {
            maybeApplyKaraokeToCurrentTrack()
        }
    }

    private suspend fun resolveSyncOnlineStream(trackId: String): ResolvedSyncTrack? {
        val st = _state.value
        if (st.offlineMode || !st.networkAvailable) return null
        if (st.uncensoredTracks) {
            val uncensoredUrl = com.yawave.app.network.FckCensorService
                .remoteReplacementUrls(trackId, allowWhenDisabled = true)
                .firstOrNull()
            if (!uncensoredUrl.isNullOrBlank()) {
                return ResolvedSyncTrack(
                    localUrlOrPath = uncensoredUrl,
                    source = TrackReadySource.ONLINE_STREAM,
                    expectFlac = false,
                    userAgent = api.userAgent(),
                )
            }
        }
        val stream = withTimeoutOrNull(10_000L) { api.streamUrl(trackId) }?.getOrNull()
        if (stream != null) {
            return ResolvedSyncTrack(
                localUrlOrPath = stream.url,
                source = TrackReadySource.ONLINE_STREAM,
                expectFlac = stream.expectsFlac(),
                userAgent = api.userAgent(),
            )
        }
        val mp3Fallback = withTimeoutOrNull(10_000L) { api.mp3Url(trackId, api.quality) }?.getOrNull()
        if (mp3Fallback != null) {
            return ResolvedSyncTrack(
                localUrlOrPath = mp3Fallback.url,
                source = TrackReadySource.ONLINE_STREAM,
                expectFlac = false,
                userAgent = api.userAgent(),
            )
        }
        return null
    }

    private suspend fun loadOrMirrorHostTrack(
        track: Track,
        url: String,
        localFilePath: String?,
        extension: String,
        expectFlac: Boolean,
        crossfadeSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
        gen: Long,
    ) {
        val player = audioPlayer ?: return
        if (syncRoomController.isActiveGuest) return
        if (cloudSyncController.isRemoteControlling && !cloudSyncController.isSimultaneousMirroring) return
        val st = _state.value
        val shouldPlay = st.player.isPlaying
        val isHost = syncRoomController.isActiveHost
        val normGainDb = resolveNormalizationGainDbFor(track)
        val canOnlineSync = !st.offlineMode && st.networkAvailable
        val mirrorFile = if (isHost) {
            localFilePath ?: withContext(ioDispatcher) {
                OfflineMusicStore.localFilePath(track.id, st.uid)
                    ?: com.yawave.app.network.FckCensorService.localReplacementPath(
                        track.id,
                        allowWhenDisabled = st.uncensoredTracks,
                    )
            }
        } else {
            null
        }
        if (gen != playbackGeneration) return
        if (isHost && (mirrorFile != null || canOnlineSync)) {
            val resolvedExt = extension.ifBlank {
                mirrorFile?.substringAfterLast('.', "mp3") ?: if (expectFlac) "flac" else "mp3"
            }
            if (crossfadeSec > 0f && shouldPlay) {
                crossfadeToPlayer(
                    player = player,
                    url = url,
                    expectFlac = expectFlac,
                    crossfadeSec = crossfadeSec,
                    djMode = djMode,
                    djSettings = djSettings,
                    seekToSec = seekToSec,
                    outgoingBpm = outgoingBpm,
                    incomingBpm = incomingBpm,
                    incomingGainTrim = incomingGainTrim,
                    normalizationGainDb = normGainDb,
                )
                activeAudioGen = gen
                expectedAudioInstance = player.state.value.playbackInstanceId
                syncRoomController.onHostTrackPrepared(
                    track = track,
                    localFilePath = mirrorFile,
                    extension = resolvedExt,
                    startPositionMs = (seekToSec * 1000f).toLong().coerceAtLeast(0L),
                    autoPlay = true,
                    streamUrl = url,
                    userAgent = api.userAgent(),
                    expectFlac = expectFlac,
                    alreadyLoadedInHostPlayer = true,
                    transitionDurationMs = (crossfadeSec * 1000f).toLong().coerceAtLeast(500L),
                    transitionDjMode = djMode,
                )
                syncHostQueueToRoom()
                return
            }
            expectedAudioInstance = 0L
            playbackWatchdog?.cancel()
            val startMs = ((pendingSeekSec ?: 0f) * 1000f).toLong().coerceAtLeast(0L)
            pendingSeekSec = null
            syncRoomController.onHostTrackPrepared(
                track = track,
                localFilePath = mirrorFile,
                extension = resolvedExt,
                startPositionMs = startMs,
                autoPlay = shouldPlay,
                streamUrl = url,
                userAgent = api.userAgent(),
                expectFlac = expectFlac,
                onHostPlayerLoaded = {
                    if (gen == playbackGeneration) {
                        activeAudioGen = gen
                        player.setTrackNormalizationGainDb(normGainDb)
                        expectedAudioInstance = player.state.value.playbackInstanceId
                    }
                },
            )
            syncHostQueueToRoom()
            return
        }
        activeAudioGen = gen
        if (crossfadeSec > 0f && shouldPlay) {
            crossfadeToPlayer(
                player = player,
                url = url,
                expectFlac = expectFlac,
                crossfadeSec = crossfadeSec,
                djMode = djMode,
                djSettings = djSettings,
                seekToSec = seekToSec,
                outgoingBpm = outgoingBpm,
                incomingBpm = incomingBpm,
                incomingGainTrim = incomingGainTrim,
                normalizationGainDb = normGainDb,
            )
        } else {
            val startPos = pendingSeekSec ?: 0f
            player.load(
                url = url,
                userAgent = api.userAgent(),
                autoPlay = shouldPlay,
                expectFlac = expectFlac,
                normalizationGainDb = normGainDb,
                startPositionSec = startPos,
            )
        }
        expectedAudioInstance = player.state.value.playbackInstanceId
    }

    private fun fallbackFromFlacToMp3(gen: Long) {
        val track = _state.value.player.currentTrack ?: return
        val livePos = audioPlayer?.state?.value?.positionSec?.takeIf { it.isFinite() && it >= 0f }
            ?: _playbackPositionSec.value
        val resumePosSec = if (livePos > 0.25f) livePos else 0f
        flacFallbackAttemptedForGen = gen
        currentStreamExpectsFlac = false
        pendingSeekSec = resumePosSec.takeIf { it > 0f }
        streamLoadJob?.cancel()
        streamLoadJob = scope.launch {
            api.mp3Url(track.id, api.quality).onSuccess { mp3Stream ->
                if (gen != playbackGeneration) return@onSuccess
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { it.copy(player = it.player.copy(formatLabel = mp3Stream.format)) }
                }
                if (audioPlayer != null) {
                    activeAudioGen = gen
                    trackEndedHandledForGen = -1L
                    val shouldPlay = _state.value.player.isPlaying
                    audioPlayer.load(
                        url = mp3Stream.url,
                        userAgent = api.userAgent(),
                        autoPlay = shouldPlay,
                        expectFlac = false,
                        normalizationGainDb = resolveNormalizationGainDbFor(track),
                        startPositionSec = resumePosSec,
                    )
                    expectedAudioInstance = audioPlayer.state.value.playbackInstanceId
                }
            }.onFailure { err ->
                if (gen != playbackGeneration) return@onFailure
                _state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                showToast(err.message ?: strings.audioLoadFailed)
            }
        }
    }

    internal fun guardGuestPlaybackControl(): Boolean {
        if (!syncRoomController.isActiveGuest) return false
        showToast(strings.guestPlaybackControlledByHost)
        return true
    }

    private fun interceptGuestPlaybackAction(
        action: GuestActionKind,
        targetPositionMs: Long? = null,
        targetQueueIndex: Int? = null,
        targetTrack: GuestRequestedTrack? = null,
    ): Boolean {
        if (!syncRoomController.isActiveGuest) return false
        val result = syncRoomController.requestGuestAction(
            action = action,
            targetPositionMs = targetPositionMs,
            targetQueueIndex = targetQueueIndex,
            targetTrack = targetTrack,
        )
        when (result) {
            GuestRequestSubmitResult.NOT_GUEST -> return false
            GuestRequestSubmitResult.SENT_FOR_APPROVAL -> {
                val detail = formatGuestActionDescription(
                    strings = strings,
                    action = action,
                    targetPositionMs = targetPositionMs,
                    targetTrackTitle = targetTrack?.title,
                )
                showToast("${strings.guestActionRequestSent}: $detail")
            }
            GuestRequestSubmitResult.SENT_ALLOWED -> Unit
            GuestRequestSubmitResult.BLOCKED_BY_POLICY -> showToast(strings.guestActionDeniedByPolicy)
            GuestRequestSubmitResult.UNSUPPORTED_BY_ROOM_VERSION ->
                showToast(strings.offlineRoomGuestActionsUnsupportedToast)
            GuestRequestSubmitResult.THROTTLED -> Unit
        }
        return true
    }

    private fun handleGuestActionFeedback(feedback: GuestActionFeedback) {
        when (feedback.decision) {
            GuestActionDecision.DENIED_BY_HOST -> showToast(strings.guestActionDeniedByHost)
            GuestActionDecision.DENIED_BY_POLICY -> showToast(strings.guestActionDeniedByPolicy)
            GuestActionDecision.EXPIRED -> showToast(strings.guestActionExpired)
            GuestActionDecision.FAILED -> {
                showToast(feedback.reason?.takeIf { it.isNotBlank() } ?: strings.guestActionFailed)
            }
            GuestActionDecision.APPROVED -> {
                when (feedback.action) {
                    GuestActionKind.PLAY_TRACK,
                    GuestActionKind.PLAY_NEXT,
                    GuestActionKind.APPEND_QUEUE,
                    GuestActionKind.SELECT_QUEUE_INDEX,
                    -> {
                        val title = feedback.targetTrackTitle?.takeIf { it.isNotBlank() }
                        val message = if (title != null) {
                            "${strings.guestActionApproved}: $title"
                        } else {
                            strings.guestActionApproved
                        }
                        showToast(message)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun prepareCurrentTrackForHostRoom() {
        if (!syncRoomController.isActiveHost) return
        if (streamLoadJob?.isActive == true) return
        val st = _state.value
        val p = st.player
        val currentTrack = p.currentTrack ?: return
        if (syncRoomController.hasLoadedHostTrack(currentTrack.id)) return
        val offlinePath = OfflineMusicStore.localFilePath(currentTrack.id, st.uid)
        val localPath = offlinePath
            ?: com.yawave.app.network.FckCensorService.localReplacementPath(
                currentTrack.id,
                allowWhenDisabled = st.uncensoredTracks,
            )
        val canOnlineSync = !st.offlineMode && st.networkAvailable
        if (localPath == null && !canOnlineSync) return

        val resolvedStreamUrl = currentTrackResolvedUrl?.takeIf { it.first == currentTrack.id }?.second
        val gen = playbackGeneration
        val playerStatus = audioPlayer?.state?.value?.status
        val alreadyLoadedInPlayer = activeAudioGen == gen && (
            playerStatus == PlaybackStatus.Playing ||
                playerStatus == PlaybackStatus.Paused ||
                (playerStatus == PlaybackStatus.Loading && (localPath != null || resolvedStreamUrl != null))
            )
        if (localPath == null && resolvedStreamUrl == null && !alreadyLoadedInPlayer) return

        val expectFlac = localPath == null && (
            currentStreamExpectsFlac ||
                resolvedStreamUrl?.contains(".flac", ignoreCase = true) == true
            )
        val ext = when {
            localPath != null -> (if (offlinePath != null) {
                OfflineMusicStore.trackMeta(currentTrack.id, st.uid)
                    ?.fileName
                    ?.substringAfterLast('.', "")
                    ?.takeIf { it.isNotBlank() }
            } else {
                null
            }) ?: localPath.substringAfterLast('.', "mp3")
            expectFlac -> "flac"
            else -> "mp3"
        }
        val effectiveStreamUrl = if (localPath == null) {
            resolvedStreamUrl ?: "online://${currentTrack.id}"
        } else {
            resolvedStreamUrl
        }
        val livePosSec = if (activeAudioGen == gen) {
            audioPlayer?.state?.value?.positionSec?.takeIf { it.isFinite() && it >= 0f } ?: _playbackPositionSec.value
        } else {
            _playbackPositionSec.value
        }
        val startPosMs = (livePosSec * 1000f).toLong().coerceAtLeast(0L)
        if (alreadyLoadedInPlayer) {
            activeAudioGen = gen
        } else {
            expectedAudioInstance = 0L
        }
        playbackWatchdog?.cancel()
        syncRoomController.onHostTrackPrepared(
            track = currentTrack,
            localFilePath = localPath,
            extension = ext,
            startPositionMs = startPosMs,
            autoPlay = p.isPlaying,
            streamUrl = effectiveStreamUrl,
            userAgent = api.userAgent(),
            expectFlac = expectFlac,
            alreadyLoadedInHostPlayer = alreadyLoadedInPlayer,
            onHostPlayerLoaded = {
                if (!alreadyLoadedInPlayer && gen == playbackGeneration && audioPlayer != null) {
                    activeAudioGen = gen
                    expectedAudioInstance = audioPlayer.state.value.playbackInstanceId
                }
            },
        )
        syncHostQueueToRoom()
    }

    private fun canHostPlayTrack(trackId: String): Boolean {
        val st = _state.value
        val hasLocal = OfflineMusicStore.localFilePath(trackId, st.uid) != null ||
            com.yawave.app.network.FckCensorService.localReplacementPath(
                trackId,
                allowWhenDisabled = st.uncensoredTracks,
            ) != null
        return hasLocal || (!st.offlineMode && st.networkAvailable)
    }

    private fun resolveTrackForHostGuestAction(requested: GuestRequestedTrack?): Track? {
        if (requested == null || requested.trackId.isBlank()) return null
        return _state.value.player.queue.firstOrNull { it.id == requested.trackId }
            ?: OfflineMusicStore.trackMeta(requested.trackId, _state.value.uid)?.toTrack()
            ?: Track(
                id = requested.trackId,
                albumId = requested.albumId,
                title = requested.title,
                artists = requested.artists,
                durationMs = requested.durationMs,
                cover = requested.cover,
                explicit = requested.explicit,
                albumTitle = requested.albumTitle,
            )
    }

    private fun executeHostApprovedGuestAction(action: HostApprovedGuestAction): String? {
        if (released) return strings.guestActionFailed
        return when (action.action) {
            GuestActionKind.PLAY -> {
                play()
                null
            }
            GuestActionKind.PAUSE -> {
                pause()
                null
            }
            GuestActionKind.SEEK -> {
                val sec = ((action.targetPositionMs ?: 0L).coerceAtLeast(0L)) / 1000f
                seekToPosition(sec)
                null
            }
            GuestActionKind.SKIP_NEXT -> {
                nextTrack()
                null
            }
            GuestActionKind.SKIP_PREV -> {
                prevTrack()
                null
            }
            GuestActionKind.SELECT_QUEUE_INDEX -> {
                val p = _state.value.player
                if (p.queue.isEmpty()) return strings.guestActionFailed
                val targetId = action.targetTrack?.trackId?.takeIf { it.isNotBlank() }
                val resolvedIdx = if (targetId != null) {
                    if (p.shuffle && shuffleOrder.size == p.queue.size) {
                        val curPos = shuffleOrder.indexOf(p.index).coerceAtLeast(0)
                        shuffleOrder.drop(curPos + 1).firstOrNull { p.queue.getOrNull(it)?.id == targetId }
                            ?: p.queue.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
                    } else {
                        ((p.index + 1).coerceAtLeast(0) until p.queue.size)
                            .firstOrNull { p.queue[it].id == targetId }
                            ?: p.queue.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
                    }
                } else {
                    null
                } ?: run {
                    val offset = action.targetQueueIndex ?: 0
                    if (p.shuffle && shuffleOrder.size == p.queue.size) {
                        val curPos = shuffleOrder.indexOf(p.index)
                        if (curPos >= 0) shuffleOrder.getOrNull(curPos + offset) else null
                    } else {
                        null
                    } ?: (p.index + offset)
                }
                if (resolvedIdx !in p.queue.indices) return strings.guestActionFailed
                if (resolvedIdx == p.index) {
                    if (!p.isPlaying) play()
                } else {
                    selectQueueIndex(resolvedIdx)
                }
                null
            }
            GuestActionKind.PLAY_TRACK -> {
                val resolved = resolveTrackForHostGuestAction(action.targetTrack)
                    ?: return strings.guestActionFailed
                if (!canHostPlayTrack(resolved.id)) {
                    return if (_state.value.offlineMode || !_state.value.networkAvailable) {
                        strings.offlineRoomTrackNotDownloadedToast
                    } else {
                        strings.guestActionFailed
                    }
                }
                if (_state.value.player.queue.isEmpty()) {
                    playQueue(listOf(resolved), 0)
                } else {
                    var insertedIdx = 0
                    _state.update { st ->
                        val p = st.player
                        val insertAt = if (p.index in p.queue.indices) {
                            (p.index + 1).coerceAtMost(p.queue.size)
                        } else {
                            0
                        }
                        insertedIdx = insertAt
                        val nextQueue = p.queue.toMutableList().apply { add(insertAt, resolved) }
                        if (p.shuffle && shuffleOrder.isNotEmpty()) {
                            val shifted = shuffleOrder.map { i -> if (i >= insertAt) i + 1 else i }.toMutableList()
                            val curPos = shifted.indexOf(p.index)
                            val insertShufflePos = if (curPos >= 0) curPos + 1 else shifted.size
                            shifted.add(insertShufflePos, insertAt)
                            shuffleOrder = shifted
                        }
                        st.copy(player = p.copy(queue = nextQueue))
                    }
                    selectQueueIndex(insertedIdx)
                }
                null
            }
            GuestActionKind.PLAY_NEXT -> {
                val resolved = resolveTrackForHostGuestAction(action.targetTrack)
                    ?: return strings.guestActionFailed
                if (!canHostPlayTrack(resolved.id)) {
                    return if (_state.value.offlineMode || !_state.value.networkAvailable) {
                        strings.offlineRoomTrackNotDownloadedToast
                    } else {
                        strings.guestActionFailed
                    }
                }
                playNextInQueue(resolved)
                null
            }
            GuestActionKind.APPEND_QUEUE -> {
                val resolved = resolveTrackForHostGuestAction(action.targetTrack)
                    ?: return strings.guestActionFailed
                if (!canHostPlayTrack(resolved.id)) {
                    return if (_state.value.offlineMode || !_state.value.networkAvailable) {
                        strings.offlineRoomTrackNotDownloadedToast
                    } else {
                        strings.guestActionFailed
                    }
                }
                appendToQueue(resolved)
                null
            }
        }
    }

    private fun startSyncGuestObserver() {
        syncGuestObserverJob?.cancel()
        syncGuestObserverJob = scope.launch {
            val guestTrackColorCache = LinkedHashMap<String, RgbColor>()
            syncRoomController.state.collect { syncState ->
                val isGuest = syncState.isActive &&
                    syncState.role == SyncRole.GUEST &&
                    syncState.transportKind != null
                if (isGuest) {
                    if (!isProjectingGuestQueue) {
                        streamLoadJob?.cancel()
                        streamLoadJob = null
                        playbackWatchdog?.cancel()
                        playbackWatchdog = null
                        activeAudioGen = -1L
                        expectedAudioInstance = 0L
                    }
                    queueExpandJob?.cancel()
                    queueExpandJob = null
                    isProjectingGuestQueue = true
                    val roomDj = syncState.activeRoomDjSettings
                    if (syncState.compatibility.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) && roomDj != null) {
                        var djChangedForGuest = false
                        var appliedCleanDj = _state.value.djSettings
                        var appliedDjMix = _state.value.djMix
                        if (savedGuestLocalDjSettings == null) {
                            val curSt = _state.value
                            savedGuestLocalDjSettings = SyncRoomDjSettings(
                                djMix = curSt.djMix,
                                djSettings = curSt.djSettings.sanitized(),
                                crossfade = curSt.crossfade,
                                crossfadeSecs = curSt.crossfadeSecs.coerceIn(1, 10),
                            )
                        }
                        val cleanDj = roomDj.djSettings.sanitized()
                        val cleanSecs = roomDj.crossfadeSecs.coerceIn(1, 10)
                        _state.update { cur ->
                            if (cur.djMix == roomDj.djMix &&
                                cur.djSettings == cleanDj &&
                                cur.crossfade == roomDj.crossfade &&
                                cur.crossfadeSecs == cleanSecs
                            ) {
                                cur
                            } else {
                                djChangedForGuest = true
                                appliedCleanDj = cleanDj
                                appliedDjMix = roomDj.djMix
                                cur.copy(
                                    djMix = roomDj.djMix,
                                    djSettings = cleanDj,
                                    crossfade = roomDj.crossfade,
                                    crossfadeSecs = cleanSecs,
                                )
                            }
                        }
                        if (djChangedForGuest) {
                            audioPlayer?.setDjSettings(appliedCleanDj, appliedDjMix)
                            settingsController.syncBeatCaptureEnabled(_state.value)
                        }
                    } else {
                        restoreGuestLocalDjSettingsIfNeeded()
                    }
                    val prevState = _state.value
                    prevState.player.queue.forEach { t ->
                        if (t.color != null) {
                            guestTrackColorCache.remove(t.id)
                            guestTrackColorCache[t.id] = t.color
                        }
                    }
                    val accountUid = prevState.uid
                    val guestQueue = buildList {
                        syncState.currentTrack?.let { curMeta ->
                            val track = curMeta.toGuestUiTrack(accountUid, guestTrackColorCache[curMeta.trackId])
                            val effectiveDurationMs = track.durationMs.takeIf { it > 0L }
                                ?: syncState.playbackDurationMs.coerceAtLeast(0L)
                            add(if (effectiveDurationMs != track.durationMs) track.copy(durationMs = effectiveDurationMs) else track)
                        }
                        syncState.upcomingTracks.forEach { add(it.toGuestUiTrack(accountUid, guestTrackColorCache[it.trackId])) }
                    }
                    guestQueue.forEach { t ->
                        if (t.color != null) {
                            guestTrackColorCache.remove(t.id)
                            guestTrackColorCache[t.id] = t.color
                        }
                    }
                    while (guestTrackColorCache.size > 64) {
                        val oldestKey = guestTrackColorCache.entries.firstOrNull()?.key ?: break
                        guestTrackColorCache.remove(oldestKey)
                    }
                    val nextIndex = if (syncState.currentTrack != null && guestQueue.isNotEmpty()) 0 else -1
                    val transitionEvent = syncState.activeTransitionEvent
                    val hasNewTransitionEvent = transitionEvent != null &&
                        transitionEvent.eventId != lastHandledGuestTransitionEventId
                    val nextIsPlaying = syncState.isPlaying || (hasNewTransitionEvent && transitionEvent.durationMs > 0L)
                    val nextPosSec = (syncState.playbackPositionMs / 1000f).coerceAtLeast(0f)
                    val nextTransitionStartSec = syncState.hostTransitionStartSec
                    val nextTransitionStartAuthoritative = syncState.hostTransitionStartAuthoritative
                    val nextIsWaveQueue = syncState.hostIsWaveQueue
                    _playbackPositionSec.value = nextPosSec
                    updateMediaTimeline(positionSec = nextPosSec, playbackRate = 1f, isBuffering = false)
                    val nextCurrentTrack = guestQueue.getOrNull(nextIndex)
                    var shouldLoadGuestMetadata: Track? = null
                    _state.update { cur ->
                        val p = cur.player
                        val prevCurrentTrack = p.currentTrack
                        val sameCurrentTrack = prevCurrentTrack?.id != null &&
                            prevCurrentTrack.id == nextCurrentTrack?.id
                        val queueUnchanged = p.queue.size == guestQueue.size &&
                            p.queue.indices.all { i ->
                                val existing = p.queue[i]
                                val incoming = guestQueue[i]
                                existing.id == incoming.id &&
                                    existing.title == incoming.title &&
                                    existing.artists == incoming.artists &&
                                    existing.durationMs == incoming.durationMs &&
                                    existing.cover == incoming.cover &&
                                    existing.color == (incoming.color ?: existing.color)
                            }
                        val modalUnchanged = cur.activeModal != ActiveModal.WaveTune
                        val metadataHydrated = sameCurrentTrack &&
                            (prevCurrentTrack.title != nextCurrentTrack.title ||
                                prevCurrentTrack.artists != nextCurrentTrack.artists) &&
                            p.lyrics == null
                        shouldLoadGuestMetadata = if (nextCurrentTrack != null && (!sameCurrentTrack || metadataHydrated)) {
                            nextCurrentTrack
                        } else {
                            null
                        }
                        if (cur.isSyncRoomGuest &&
                            cur.syncRoomTransitionStartSec == nextTransitionStartSec &&
                            cur.syncRoomTransitionStartAuthoritative == nextTransitionStartAuthoritative &&
                            modalUnchanged &&
                            queueUnchanged &&
                            p.index == nextIndex &&
                            p.isPlaying == nextIsPlaying &&
                            !p.shuffle &&
                            p.repeatMode == RepeatMode.Off &&
                            p.isWaveQueue == nextIsWaveQueue &&
                            !p.trailerMode
                        ) {
                            cur
                        } else {
                            cur.copy(
                                isSyncRoomGuest = true,
                                syncRoomTransitionStartSec = nextTransitionStartSec,
                                syncRoomTransitionStartAuthoritative = nextTransitionStartAuthoritative,
                                activeModal = if (cur.activeModal == ActiveModal.WaveTune) null else cur.activeModal,
                                player = p.copy(
                                    queue = if (queueUnchanged) p.queue else guestQueue,
                                    index = nextIndex,
                                    isPlaying = nextIsPlaying,
                                    positionSec = nextPosSec,
                                    shuffle = false,
                                    repeatMode = RepeatMode.Off,
                                    isWaveQueue = nextIsWaveQueue,
                                    trailerMode = false,
                                    sourceTitle = "",
                                    sourceHeader = "",
                                    sourceTarget = "",
                                    lyrics = if (sameCurrentTrack) p.lyrics else null,
                                    lyricsLoading = if (sameCurrentTrack) p.lyricsLoading else false,
                                    similarTracks = if (sameCurrentTrack) p.similarTracks else emptyList(),
                                ),
                            )
                        }
                    }
                    shouldLoadGuestMetadata?.let(::loadTrackMetadata)
                    if (hasNewTransitionEvent) {
                        lastHandledGuestTransitionEventId = transitionEvent.eventId
                        val currentState = _state.value
                        val outgoingTrack = when {
                            transitionEvent.fromTrackId != null &&
                                prevState.player.currentTrack?.id == transitionEvent.fromTrackId ->
                                prevState.player.currentTrack
                            transitionEvent.fromTrackId != null ->
                                prevState.player.queue.firstOrNull { it.id == transitionEvent.fromTrackId }
                                    ?: currentState.player.queue.firstOrNull { it.id == transitionEvent.fromTrackId }
                            else -> prevState.player.currentTrack
                        }
                        val incomingTrack = currentState.player.currentTrack?.takeIf { it.id == transitionEvent.toTrackId }
                            ?: currentState.player.queue.firstOrNull { it.id == transitionEvent.toTrackId }
                            ?: guestQueue.firstOrNull { it.id == transitionEvent.toTrackId }
                        val resolvedOutgoingColor = outgoingTrack?.color
                            ?: transitionEvent.fromTrackId?.let { guestTrackColorCache[it] }
                        val resolvedIncomingColor = incomingTrack?.color
                            ?: guestTrackColorCache[transitionEvent.toTrackId]
                        startMixVisual(
                            outgoingColor = resolvedOutgoingColor,
                            incomingColor = resolvedIncomingColor,
                            crossfadeSec = transitionEvent.durationMs / 1000f,
                            isDjMix = transitionEvent.isDjMode,
                            outgoingTrackId = outgoingTrack?.id ?: transitionEvent.fromTrackId.orEmpty(),
                            incomingTrackId = incomingTrack?.id ?: transitionEvent.toTrackId,
                            allowWhileStarting = true,
                        )
                        val activeMixId = _state.value.activeMixVisual?.id
                        if (activeMixId != null &&
                            incomingTrack != null &&
                            resolvedIncomingColor == null &&
                            !incomingTrack.cover.isNullOrBlank() &&
                            !currentState.offlineMode &&
                            currentState.networkAvailable
                        ) {
                            val url = incomingTrack.coverUrl(50)
                            if (url != null) {
                                mixVisualNextColorJob = scope.launch {
                                    val rgb = CoverColorSampler.sample(api.client, url) ?: return@launch
                                    _state.update { s ->
                                        val updatedQueue = s.player.queue.map { q ->
                                            if (q.id == incomingTrack.id && q.color == null) q.copy(color = rgb) else q
                                        }
                                        val updatedMix = s.activeMixVisual?.let { mix ->
                                            if (mix.id == activeMixId && mix.incomingColor == null) {
                                                mix.copy(incomingColor = rgb)
                                            } else {
                                                mix
                                            }
                                        }
                                        s.copy(
                                            player = s.player.copy(queue = updatedQueue),
                                            activeMixVisual = updatedMix,
                                        )
                                    }
                                }
                            }
                        }
                    } else if (
                        _state.value.activeMixVisual?.isLeadIn == false &&
                        (transitionEvent == null || (!syncState.isPlaying && !syncState.isTransitionActive))
                    ) {
                        clearMixVisual()
                    }
                } else {
                    val wasProjecting = isProjectingGuestQueue
                    val wasGuest = wasProjecting ||
                        _state.value.isSyncRoomGuest ||
                        _state.value.syncRoomTransitionStartSec != null ||
                        _state.value.syncRoomTransitionStartAuthoritative ||
                        lastHandledGuestTransitionEventId != 0L
                    isProjectingGuestQueue = false
                    lastHandledGuestTransitionEventId = 0L
                    guestTrackColorCache.clear()
                    if (wasGuest) {
                        if (wasProjecting) {
                            metadataJob?.cancel()
                            _playbackPositionSec.value = 0f
                        }
                        _state.update { cur ->
                            cur.copy(
                                isSyncRoomGuest = false,
                                syncRoomTransitionStartSec = null,
                                syncRoomTransitionStartAuthoritative = false,
                                player = if (wasProjecting) {
                                    cur.player.copy(
                                        queue = emptyList(),
                                        index = -1,
                                        isPlaying = false,
                                        positionSec = 0f,
                                        formatLabel = "",
                                        isWaveQueue = false,
                                        sourceTitle = "",
                                        sourceHeader = "",
                                        sourceTarget = "",
                                        lyrics = null,
                                        lyricsLoading = false,
                                        similarTracks = emptyList(),
                                    )
                                } else {
                                    cur.player
                                },
                            )
                        }
                        clearMixVisual()
                    }
                    if (savedGuestLocalDjSettings != null) {
                        restoreGuestLocalDjSettingsIfNeeded()
                    }
                }
            }
        }
    }

    private fun SyncTrackMetadata.toGuestUiTrack(
        accountUid: String,
        cachedColor: RgbColor? = null,
    ): Track {
        val syncedColor = coverColorRgb?.let { rgb ->
            RgbColor(
                r = (rgb ushr 16) and 0xFF,
                g = (rgb ushr 8) and 0xFF,
                b = rgb and 0xFF,
            )
        }
        val resolvedColor = syncedColor ?: cachedColor
        val offlineTrack = OfflineMusicStore.trackMeta(trackId, accountUid)?.toTrack()
        if (offlineTrack != null) {
            return offlineTrack.copy(
                cover = coverUrlOrLocalPath ?: offlineTrack.cover,
                color = offlineTrack.color ?: resolvedColor,
                durationMs = if (offlineTrack.durationMs > 0L) offlineTrack.durationMs else durationMs,
            )
        }
        return Track(
            id = trackId,
            title = title,
            artists = artists,
            durationMs = durationMs,
            cover = coverUrlOrLocalPath,
            color = resolvedColor,
        )
    }

    private fun maybeUpdateGuestMixVisualLeadIn(
        positionSec: Float,
        isAudioPlaying: Boolean,
        isLoading: Boolean = false,
    ) {
        if (isLoading) return
        val st = _state.value
        if (!isAudioPlaying) {
            if (st.activeMixVisual?.isLeadIn == true) {
                clearMixVisual()
            }
            return
        }
        if (st.activeMixVisual?.isLeadIn == false) return
        val mixOutSec = computeTransitionStartSec(st)
        if (mixOutSec == null) {
            if (st.activeMixVisual?.isLeadIn == true) {
                clearMixVisual()
            }
            return
        }
        val currentTrack = st.player.currentTrack ?: return
        val nextTrack = st.player.queue.getOrNull(st.player.index + 1)
        if (nextTrack == null) {
            if (st.activeMixVisual?.isLeadIn == true) {
                clearMixVisual()
            }
            return
        }
        val fadeSec = if (st.djMix) {
            if (st.djSettings.engineVersion == DjEngineVersion.V2) {
                val dj = st.djSettings.sanitized()
                if (dj.v2Mode == DjV2Mode.Auto) {
                    st.activeDjPlan?.takeIf { it.currentTrackId == currentTrack.id }?.durationSec ?: dj.durationSec
                } else {
                    dj.durationSec
                }
            } else {
                com.yawave.app.audio.DjCrossover.DJ_DURATION_SECS
            }
        } else {
            st.crossfadeSecs.toFloat()
        }
        val djStyle = if (st.djMix && st.djSettings.engineVersion == DjEngineVersion.V2) {
            val dj = st.djSettings.sanitized()
            if (dj.v2Mode == DjV2Mode.Auto) {
                st.activeDjPlan?.takeIf { it.currentTrackId == currentTrack.id }?.resolvedSettings?.transitionStyle
                    ?: dj.transitionStyle
            } else {
                dj.transitionStyle
            }
        } else {
            null
        }
        maybeStartMixVisualLeadIn(
            outgoingTrack = currentTrack,
            incomingTrack = nextTrack,
            timeUntilMixSec = mixOutSec - positionSec,
            crossfadeSec = fadeSec,
            isDjMix = st.djMix,
            djStyle = djStyle,
        )
    }

    private fun onAudioStateChanged(audio: AudioPlaybackState) {
        if (syncRoomController.isActiveGuest) {
            val isAudioPlaying = audio.status == PlaybackStatus.Playing
            val isLoading = audio.status == PlaybackStatus.Loading
            val nextPos = if (audio.positionSec >= 0f) audio.positionSec else _playbackPositionSec.value
            _playbackPositionSec.value = nextPos
            updateMediaTimeline(
                positionSec = nextPos,
                playbackRate = audio.playbackRate,
                isBuffering = isLoading || audio.buffering,
            )
            _state.update { cur ->
                val curTrack = cur.player.currentTrack
                val updatedQueue = if (curTrack != null &&
                    curTrack.durationMs <= 0L &&
                    audio.durationSec.isFinite() &&
                    audio.durationSec > 0f
                ) {
                    val durMs = (audio.durationSec * 1000f).toLong().coerceAtLeast(1L)
                    cur.player.queue.mapIndexed { idx, t ->
                        if (idx == cur.player.index) t.copy(durationMs = durMs) else t
                    }
                } else {
                    null
                }
                if (cur.player.isPlaying == isAudioPlaying && updatedQueue == null) {
                    cur
                } else {
                    cur.copy(
                        player = cur.player.copy(
                            queue = updatedQueue ?: cur.player.queue,
                            isPlaying = isAudioPlaying,
                            positionSec = nextPos,
                        ),
                    )
                }
            }
            maybeUpdateGuestMixVisualLeadIn(nextPos, isAudioPlaying, isLoading)
            return
        }
        if (activeAudioGen != playbackGeneration) return
        if (expectedAudioInstance != 0L && audio.playbackInstanceId != expectedAudioInstance) return
        if (cloudSyncController.isRemoteControlling) {
            if (audio.status == PlaybackStatus.Playing || audio.status == PlaybackStatus.Paused) {
                val pending = pendingSeekSec
                if (pending != null) {
                    pendingSeekSec = null
                    if (kotlin.math.abs(audio.positionSec - pending) > 1.0f) {
                        audioPlayer?.seekTo(pending)
                    }
                }
            }
            return
        }
        val gen = playbackGeneration
        val audible = audio.status == PlaybackStatus.Playing && !audio.buffering
        updateListenedTime(audible)
        if (audio.buffering || audio.status == PlaybackStatus.Loading) {
            if (bufferingStartedAtMs == 0L) bufferingStartedAtMs = currentEpochMillis()
            armPlaybackWatchdog()
        } else {
            bufferingStartedAtMs = 0L
            playbackWatchdog?.cancel()
        }
        if (audible && startedFeedbackGeneration != gen) {
            startedFeedbackGeneration = gen
            recordWaveFeedback("trackStarted", _state.value.player.currentTrack)
        }
        if (currentStreamExpectsFlac &&
            audio.audioCodec.isNotEmpty() &&
            !audio.audioCodec.equals("flac", ignoreCase = true) &&
            flacFallbackAttemptedForGen != gen
        ) {
            fallbackFromFlacToMp3(gen)
            return
        }
        when (audio.status) {
            PlaybackStatus.Playing, PlaybackStatus.Paused -> {
                val isAudioPlaying = audio.status == PlaybackStatus.Playing
                if (audible) {
                    waveController.onOfflineWaveTrackPlaying()
                }
                if (isAudioPlaying && preloadedTriggeredForGen != gen) {
                    preloadedTriggeredForGen = gen
                    scheduleNextTrackPreload()
                }
                val pending = pendingSeekSec
                if (pending != null) {
                    pendingSeekSec = null
                    if (kotlin.math.abs(audio.positionSec - pending) > 1.0f) {
                        audioPlayer?.seekTo(pending)
                        _playbackPositionSec.value = pending
                        updateMediaTimeline(
                            positionSec = pending,
                            playbackRate = audio.playbackRate,
                            isBuffering = true,
                            bumpEpoch = true,
                        )
                        _state.update { it.copy(player = it.player.copy(isPlaying = isAudioPlaying, positionSec = pending)) }
                        return
                    }
                    val syncedPos = if (audio.positionSec >= 0f) audio.positionSec else pending
                    _state.update { it.copy(player = it.player.copy(isPlaying = isAudioPlaying, positionSec = syncedPos)) }
                }
                val nextPos = if (audio.positionSec >= 0f) audio.positionSec else _playbackPositionSec.value
                _playbackPositionSec.value = nextPos
                updateMediaTimeline(
                    positionSec = nextPos,
                    playbackRate = audio.playbackRate,
                    isBuffering = audio.buffering,
                )
                val currentPlaying = _state.value.player.isPlaying
                val effectivePlaying = if (!isAudioPlaying && syncRoomController.isHostTransitioning) {
                    currentPlaying
                } else {
                    isAudioPlaying
                }
                if (currentPlaying != effectivePlaying) {
                    _state.update { cur ->
                        val nextEffective = if (!isAudioPlaying && syncRoomController.isHostTransitioning) {
                            cur.player.isPlaying
                        } else {
                            isAudioPlaying
                        }
                        if (cur.player.isPlaying == nextEffective) {
                            cur
                        } else {
                            cur.copy(player = cur.player.copy(isPlaying = nextEffective, positionSec = nextPos))
                        }
                    }
                }
                if (audio.positionSec >= 0f && isAudioPlaying) {
                    val now = currentEpochMillis()
                    if (now - lastPeriodicPersistAtMs >= 10_000L) {
                        lastPeriodicPersistAtMs = now
                        lastPlayedAtMs = now
                        persistSettingsDebounced()
                    }
                    val st = _state.value
                    val p = st.player
                    cloudSyncController.onLocalProgressTick(
                        positionMs = (audio.positionSec * 1000f).toLong().coerceAtLeast(0L),
                        durationMs = (p.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
                        isPlaying = true,
                        speed = p.playbackSpeed.toDouble(),
                    )
                    val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
                    if (p.trailerMode &&
                        audio.positionSec >= trailerLimitSec &&
                        trailerLimitHandledForGen != gen
                    ) {
                        trailerLimitHandledForGen = gen
                        handleTrailerPreviewLimitReached()
                        return
                    }
                    if ((st.crossfade || st.djMix) &&
                        !p.trailerMode &&
                        p.repeatMode != RepeatMode.One &&
                        crossfadeTriggeredForGen != gen
                    ) {
                        val dur = p.durationSec
                        if (st.djMix && st.djSettings.engineVersion == DjEngineVersion.V2) {
                            val dj = st.djSettings.sanitized()
                            val currentTrack = p.currentTrack
                            val nextIdx = computeNextIndex(p, reshuffleOnWrap = false)
                            val nextTrack = nextIdx?.let { p.queue.getOrNull(it) }
                            if (currentTrack != null && nextTrack != null) {
                                if (dj.v2Mode == DjV2Mode.Auto) {
                                    if (!currentTrack.isNonMusic() && dur >= dj.minTrackLengthSec) {
                                        val curProfile = getCachedTrackProfile(currentTrack.id)
                                            ?: metadataProfileFor(currentTrack)
                                        val nextProfile = getCachedTrackProfile(nextTrack.id)
                                            ?: metadataProfileFor(nextTrack)
                                        val plan = st.activeDjPlan?.takeIf {
                                            it.currentTrackId == currentTrack.id && it.nextTrackId == nextTrack.id
                                        } ?: AutoDjPlanner.plan(curProfile, nextProfile, dj)
                                        val isMidTrackOut = plan.mixOutSec < dur - plan.durationSec - 4f
                                        val triggerHit = if (isMidTrackOut) {
                                            (djMixOutBypassedForGen != gen &&
                                                audio.positionSec in plan.mixOutSec..(plan.mixOutSec + 4f)) ||
                                                (dur - audio.positionSec <= plan.durationSec + 1.5f)
                                        } else {
                                            audio.positionSec >= plan.mixOutSec ||
                                                dur - audio.positionSec <= plan.durationSec + 1.5f
                                        }
                                        if (triggerHit) {
                                            val targetIdx = computeNextIndex(p, reshuffleOnWrap = true) ?: nextIdx
                                            val targetNext = p.queue.getOrNull(targetIdx) ?: nextTrack
                                            val effectivePlan = if (targetNext.id != nextTrack.id) {
                                                val targetProfile = getCachedTrackProfile(targetNext.id)
                                                    ?: metadataProfileFor(targetNext)
                                                AutoDjPlanner.plan(curProfile, targetProfile, dj)
                                            } else {
                                                plan
                                            }
                                            crossfadeTriggeredForGen = gen
                                            autoDownloadFinishedTrack()
                                            if (p.isWaveQueue) {
                                                recordWaveFeedback("trackFinished", currentTrack, audio.positionSec)
                                            }
                                            val fadeSec = effectivePlan.durationSec
                                            val cueInSec = computeSafeCueInSec(effectivePlan.mixInSec, targetNext, fadeSec)
                                            DjTelemetryBus.snapshotOutgoingTelemetry()
                                            val liveBpm = DjTelemetryBus.detectedBpm.takeIf {
                                                it > 0f && DjTelemetryBus.bpmConfidence >= 0.35f
                                            }
                                            selectQueueIndexInternal(
                                                index = targetIdx,
                                                recordFeedback = false,
                                                crossfadeSec = fadeSec,
                                                djMode = true,
                                                djSettings = effectivePlan.resolvedSettings,
                                                seekToSec = cueInSec,
                                                outgoingBpm = effectivePlan.outgoingBpm ?: liveBpm,
                                                incomingBpm = effectivePlan.incomingBpm,
                                                incomingGainTrim = if (st.normalizeVolume) 1.0f else effectivePlan.incomingGainTrim,
                                            )
                                            return
                                        } else {
                                            val upcomingTriggerSec = if (isMidTrackOut && djMixOutBypassedForGen == gen) {
                                                (dur - plan.durationSec - 1.5f).coerceAtLeast(0f)
                                            } else {
                                                plan.mixOutSec
                                            }
                                            maybeStartMixVisualLeadIn(
                                                outgoingTrack = currentTrack,
                                                incomingTrack = nextTrack,
                                                timeUntilMixSec = upcomingTriggerSec - audio.positionSec,
                                                crossfadeSec = plan.durationSec,
                                                isDjMix = true,
                                                djStyle = plan.resolvedSettings.transitionStyle,
                                            )
                                        }
                                    }
                                } else {
                                    if (dur >= dj.minTrackLengthSec && dur > dj.durationSec + 5f) {
                                        val nextDur = (nextTrack.durationMs / 1000f).coerceAtLeast(1f)
                                        val curProfile = getCachedTrackProfile(currentTrack.id)
                                            ?: metadataProfileFor(currentTrack)
                                        val nextProfile = getCachedTrackProfile(nextTrack.id)
                                            ?: metadataProfileFor(nextTrack)
                                        val manual = AutoDjPlanner.resolveManualCuePoints(
                                            currentDurSec = dur,
                                            nextDurSec = nextDur,
                                            currentProfile = curProfile,
                                            nextProfile = nextProfile,
                                            settings = dj,
                                        )
                                        val isMidTrackOut = manual.mixOutSec < dur - manual.durationSec - 4f
                                        val triggerHit = if (dj.mixOutMode == DjMixOutMode.FromEnd) {
                                            val remaining = dur - audio.positionSec
                                            val normalTrigger = if (isMidTrackOut) {
                                                (djMixOutBypassedForGen != gen &&
                                                    audio.positionSec in manual.mixOutSec..(manual.mixOutSec + 4f)) ||
                                                    (remaining <= manual.durationSec + 1.5f)
                                            } else {
                                                audio.positionSec >= manual.mixOutSec
                                            }
                                            val smartTrimTrigger = dj.smartOutroTrim &&
                                                djMixOutBypassedForGen != gen &&
                                                audio.positionSec >= maxOf(10f, dur * 0.4f) &&
                                                remaining <= manual.durationSec + dj.earlyOutroOffsetSec + 8f &&
                                                DjTelemetryBus.lowEnergySec >= 1.2f
                                            normalTrigger || smartTrimTrigger
                                        } else {
                                            (djMixOutBypassedForGen != gen &&
                                                audio.positionSec in manual.mixOutSec..(manual.mixOutSec + 4f)) ||
                                                (dur - audio.positionSec <= manual.durationSec + 1.5f)
                                        }
                                        if (triggerHit) {
                                            val targetIdx = computeNextIndex(p, reshuffleOnWrap = true) ?: nextIdx
                                            val targetNext = p.queue.getOrNull(targetIdx) ?: nextTrack
                                            val effectiveNextProfile = if (targetNext.id != nextTrack.id) {
                                                getCachedTrackProfile(targetNext.id) ?: metadataProfileFor(targetNext)
                                            } else {
                                                nextProfile
                                            }
                                            val effectiveManual = if (targetNext.id != nextTrack.id) {
                                                val targetDur = (targetNext.durationMs / 1000f).coerceAtLeast(1f)
                                                AutoDjPlanner.resolveManualCuePoints(
                                                    currentDurSec = dur,
                                                    nextDurSec = targetDur,
                                                    currentProfile = curProfile,
                                                    nextProfile = effectiveNextProfile,
                                                    settings = dj,
                                                )
                                            } else {
                                                manual
                                            }
                                            crossfadeTriggeredForGen = gen
                                            autoDownloadFinishedTrack()
                                            if (p.isWaveQueue) {
                                                recordWaveFeedback("trackFinished", currentTrack, audio.positionSec)
                                            }
                                            val fadeSec = effectiveManual.durationSec
                                            val cueInSec = computeSafeCueInSec(effectiveManual.mixInSec, targetNext, fadeSec)
                                            DjTelemetryBus.snapshotOutgoingTelemetry()
                                            val outgoingBpm = DjTelemetryBus.detectedBpm.takeIf {
                                                it > 0f && DjTelemetryBus.bpmConfidence >= 0.35f
                                            }
                                            val incomingBpm = effectiveNextProfile.takeIf { it.isFullAnalysis }?.bpm
                                            selectQueueIndexInternal(
                                                index = targetIdx,
                                                recordFeedback = false,
                                                crossfadeSec = fadeSec,
                                                djMode = true,
                                                djSettings = dj,
                                                seekToSec = cueInSec,
                                                outgoingBpm = outgoingBpm,
                                                incomingBpm = incomingBpm,
                                                incomingGainTrim = null,
                                            )
                                            return
                                        } else {
                                            val upcomingTriggerSec = if ((isMidTrackOut || dj.mixOutMode != DjMixOutMode.FromEnd) &&
                                                djMixOutBypassedForGen == gen
                                            ) {
                                                (dur - manual.durationSec - 1.5f).coerceAtLeast(0f)
                                            } else {
                                                manual.mixOutSec
                                            }
                                            maybeStartMixVisualLeadIn(
                                                outgoingTrack = currentTrack,
                                                incomingTrack = nextTrack,
                                                timeUntilMixSec = upcomingTriggerSec - audio.positionSec,
                                                crossfadeSec = manual.durationSec,
                                                isDjMix = true,
                                                djStyle = dj.transitionStyle,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            val fadeSec = if (st.djMix) {
                                com.yawave.app.audio.DjCrossover.DJ_DURATION_SECS
                            } else {
                                st.crossfadeSecs.toFloat()
                            }
                            if (dur > 3f * fadeSec) {
                                if (dur - audio.positionSec <= fadeSec) {
                                    val nextIdx = computeNextIndex(p, reshuffleOnWrap = true)
                                    if (nextIdx != null) {
                                        crossfadeTriggeredForGen = gen
                                        autoDownloadFinishedTrack()
                                        if (p.isWaveQueue) {
                                            recordWaveFeedback("trackFinished", p.currentTrack, audio.positionSec)
                                        }
                                        selectQueueIndexInternal(
                                            index = nextIdx,
                                            recordFeedback = false,
                                            crossfadeSec = fadeSec,
                                            djMode = st.djMix,
                                        )
                                        return
                                    }
                                } else {
                                    val currentTrack = p.currentTrack
                                    val nextTrack = computeNextIndex(p, reshuffleOnWrap = false)
                                        ?.let { p.queue.getOrNull(it) }
                                    if (currentTrack != null && nextTrack != null) {
                                        maybeStartMixVisualLeadIn(
                                            outgoingTrack = currentTrack,
                                            incomingTrack = nextTrack,
                                            timeUntilMixSec = (dur - fadeSec) - audio.positionSec,
                                            crossfadeSec = fadeSec,
                                            isDjMix = st.djMix,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PlaybackStatus.Ended -> {
                if (trackEndedHandledForGen != gen) {
                    trackEndedHandledForGen = gen
                    handleTrackEnded()
                }
            }

            PlaybackStatus.Error -> {
                if (activeUncensoredUrl?.startsWith(com.yawave.app.network.FckCensorService.KAJITSY_MIRROR_ORIGIN, ignoreCase = true) == true) {
                    com.yawave.app.network.FckCensorService.reportMirrorFailure()
                }
                if (remainingUncensoredUrls.isNotEmpty() && audioPlayer != null) {
                    val nextUrl = remainingUncensoredUrls.removeFirst()
                    activeUncensoredUrl = nextUrl
                    activeAudioGen = gen
                    trackEndedHandledForGen = -1L
                    val curTrack = _state.value.player.currentTrack
                    audioPlayer.load(
                        url = nextUrl,
                        userAgent = api.userAgent(),
                        autoPlay = _state.value.player.isPlaying,
                        expectFlac = false,
                        normalizationGainDb = resolveNormalizationGainDbFor(curTrack),
                    )
                    expectedAudioInstance = audioPlayer.state.value.playbackInstanceId
                    return
                }
                if (currentStreamExpectsFlac && flacFallbackAttemptedForGen != gen) {
                    fallbackFromFlacToMp3(gen)
                    return
                }
                if (waveController.playbackUnavailable(_state.value.player.currentTrack)) return
                if (trackEndedHandledForGen != gen) {
                    trackEndedHandledForGen = gen
                    _state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    updateMediaTimeline(
                        positionSec = _playbackPositionSec.value,
                        playbackRate = 1f,
                        isBuffering = false,
                    )
                    audio.error?.takeIf { it.isNotBlank() }?.let(::showToast)
                }
            }

            PlaybackStatus.Loading -> {
                updateMediaTimeline(
                    positionSec = _playbackPositionSec.value,
                    playbackRate = audio.playbackRate,
                    isBuffering = true,
                )
            }

            PlaybackStatus.Idle -> {
                updateMediaTimeline(
                    positionSec = _playbackPositionSec.value,
                    playbackRate = 1f,
                    isBuffering = false,
                )
            }
        }
    }

    private fun updateListenedTime(playing: Boolean) {
        listeningSince?.let { previous ->
            listenedMs += previous.elapsedNow().inWholeMilliseconds.coerceAtLeast(0L)
        }
        listeningSince = if (playing) TimeSource.Monotonic.markNow() else null
    }

    internal fun recordLocalWaveFeedback(kind: String, track: Track?) {
        val uid = _state.value.uid.takeIf { it.isNotBlank() } ?: return
        track ?: return
        val type = when (kind) {
            "trackStarted" -> OfflineWaveFeedbackType.Started
            "trackFinished" -> OfflineWaveFeedbackType.Finished
            "skip" -> OfflineWaveFeedbackType.Skipped
            "like" -> OfflineWaveFeedbackType.Liked
            "dislike" -> OfflineWaveFeedbackType.Disliked
            "unlike" -> OfflineWaveFeedbackType.Unliked
            "undislike" -> OfflineWaveFeedbackType.Undisliked
            else -> return
        }
        if (type == OfflineWaveFeedbackType.Finished || type == OfflineWaveFeedbackType.Skipped) {
            if (terminalFeedbackGeneration == playbackGeneration) return
            terminalFeedbackGeneration = playbackGeneration
        }
        updateListenedTime(listeningSince != null)
        val duration = if (track.id == _state.value.player.currentTrack?.id && type in setOf(OfflineWaveFeedbackType.Finished, OfflineWaveFeedbackType.Skipped, OfflineWaveFeedbackType.Disliked)) listenedMs else 0L
        val now = currentEpochMillis()
        val event = OfflineWaveFeedback("$now-${++feedbackSequence}", now / 1000L, track.id, type, duration / 1000f, totalPlayedMs = duration)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { withContext(ioDispatcher + NonCancellable) { offlineWaveStorage.update(uid) { it.withFeedback(event) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { showToast(error.message ?: strings.loadingError) }
        }
    }

    private fun releasePlaybackFiles() {
        playbackFileReleaseJob?.cancel()
        activePlaybackFile?.let(OfflineMusicStore::releaseTrack)
        activePlaybackFile = null
        outgoingPlaybackFiles.toList().forEach(OfflineMusicStore::releaseTrack)
        outgoingPlaybackFiles.clear()
    }

    internal fun stopUnavailablePlayback() {
        playbackWatchdog?.cancel()
        tickerJob?.cancel()
        updateListenedTime(false)
        clearPreloadedNext()
        crossfadeActiveUntilMs = 0L
        clearMixVisual()
        remainingUncensoredUrls.clear()
        activeUncensoredUrl = null
        audioPlayer?.stop()
        DjTelemetryBus.resetTrack()
        releasePlaybackFiles()
    }

    private fun armPlaybackWatchdog() {
        if (playbackWatchdog?.isActive == true || !_state.value.player.isPlaying ||
            !_state.value.player.isWaveQueue || activeWaveStation != WAVE) return
        val generation = playbackGeneration
        val instance = expectedAudioInstance
        playbackWatchdog = scope.launch {
            delay(10_000L)
            if (generation != playbackGeneration || !_state.value.player.isPlaying ||
                (instance != 0L && expectedAudioInstance != instance)) return@launch
            playbackWatchdog = null
            if (currentStreamExpectsFlac && flacFallbackAttemptedForGen != generation) {
                fallbackFromFlacToMp3(generation)
            } else {
                waveController.playbackUnavailable(_state.value.player.currentTrack)
            }
        }
    }

    private fun handleTrailerPreviewLimitReached() {
        val p = _state.value.player
        if (!p.trailerMode || p.queue.isEmpty()) return
        val nextIdx = p.index + 1
        if (nextIdx < p.queue.size) {
            selectQueueIndexInternal(nextIdx, recordFeedback = false)
        } else {
            val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
            _playbackPositionSec.value = trailerLimitSec
            updateMediaTimeline(positionSec = trailerLimitSec, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
            _state.update { it.copy(player = it.player.copy(positionSec = trailerLimitSec, isPlaying = false)) }
            if (audioPlayer != null) {
                audioPlayer.pause()
            } else {
                tickerJob?.cancel()
            }
        }
    }

    private fun handleTrackEnded() {
        val p = _state.value.player
        if (p.queue.isEmpty()) return
        if (p.trailerMode) {
            val nextIdx = p.index + 1
            if (nextIdx < p.queue.size) {
                selectQueueIndexInternal(nextIdx, recordFeedback = false)
            } else {
                val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
                val endPos = if (p.durationSec > 0f) minOf(p.durationSec, trailerLimitSec) else _playbackPositionSec.value
                _playbackPositionSec.value = endPos
                updateMediaTimeline(positionSec = endPos, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
                _state.update { it.copy(player = it.player.copy(positionSec = endPos, isPlaying = false)) }
            }
            return
        }
        autoDownloadFinishedTrack()
        cloudSyncController.onLocalTrackEnded(
            reason = PlayChangeReason.FINISH,
            positionMs = ((p.currentTrack?.durationMs ?: 0L).takeIf { it > 0L }
                ?: (_playbackPositionSec.value * 1000f).toLong()).coerceAtLeast(0L),
        )
        if (p.sleepTimerEndOfTrack) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            pause()
            _state.update {
                it.copy(
                    player = it.player.copy(
                        sleepTimerEndOfTrack = false,
                        sleepTimerRemainingSec = null,
                    ),
                )
            }
            return
        }
        if (p.repeatMode == RepeatMode.One) {
            restartCurrentTrack()
            return
        }
        if (p.isWaveQueue) {
            recordWaveFeedback("trackFinished", p.currentTrack, p.durationSec)
        }
        val nextIdx = computeNextIndex(p, reshuffleOnWrap = true)
        if (nextIdx != null) {
            selectQueueIndexInternal(nextIdx, recordFeedback = false)
        } else if (p.isWaveQueue) {
            maybeFetchMoreWaveTracks(advanceOnArrival = true)
        } else {
            _playbackPositionSec.value = p.durationSec
            updateMediaTimeline(positionSec = p.durationSec, playbackRate = 1f, isBuffering = false, bumpEpoch = true)
            _state.update { it.copy(player = it.player.copy(positionSec = p.durationSec, isPlaying = false)) }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                delay(500L)
                val p = _state.value.player
                if (!p.isPlaying || p.currentTrack == null) break
                val dur = p.durationSec
                val nextPos = _playbackPositionSec.value + 0.5f
                val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
                if (p.trailerMode && nextPos >= trailerLimitSec && trailerLimitHandledForGen != playbackGeneration) {
                    trailerLimitHandledForGen = playbackGeneration
                    handleTrailerPreviewLimitReached()
                    if (!_state.value.player.isPlaying) break
                } else if (dur > 0f && nextPos >= dur) {
                    handleTrackEnded()
                    if (!_state.value.player.isPlaying) break
                } else {
                    _playbackPositionSec.value = nextPos
                    updateMediaTimeline(positionSec = nextPos, playbackRate = 1f, isBuffering = false)
                }
            }
        }
    }

    private fun loadTrackMetadata(track: Track) {
        metadataJob?.cancel()
        val fetchOnlineMetadata = !_state.value.offlineMode && _state.value.networkAvailable
        metadataJob = scope.launch {
            if (!isTestScope) delay(350L)
            if (_state.value.player.currentTrack?.id != track.id) return@launch
            launch {
                _state.update { it.copy(player = it.player.copy(lyricsLoading = true)) }
                val lyrics = loadLyricsForTrack(track)
                if (_state.value.player.currentTrack?.id == track.id) {
                    _state.update { st ->
                        st.copy(player = st.player.copy(lyrics = lyrics, lyricsLoading = false))
                    }
                    maybeAutoSyncCurrentTrackLyrics()
                }
            }
            if (fetchOnlineMetadata) {
                launch {
                    val similar = api.similarTracks(track.id).getOrNull().orEmpty()
                    if (_state.value.player.currentTrack?.id == track.id) {
                        _state.update { it.copy(player = it.player.copy(similarTracks = similar)) }
                    }
                }
                launch {
                    coroutineScope {
                        track.allArtists()
                            .filter { it.id.isNotBlank() }
                            .take(4)
                            .map { artist -> async { fetchArtistBrief(artist.id) } }
                            .awaitAll()
                    }
                }
            }
        }
    }

    fun openTrackInfoPanel(track: Track) {
        val currentPlayer = _state.value.player
        val existingLyrics = if (currentPlayer.currentTrack?.id == track.id) currentPlayer.lyrics else null
        val existingSimilar =
            if (currentPlayer.currentTrack?.id == track.id) currentPlayer.similarTracks else emptyList()
        _state.update {
            it.copy(
                player = it.player.copy(fullscreenOpen = false, sidePanel = PlayerSidePanel.None),
                trackInfoPanel = TrackInfoPanelUiState(
                    track = track,
                    lyrics = existingLyrics,
                    similarTracks = existingSimilar,
                    loading = true,
                ),
            )
        }
        loadTrackInfoPanelData(track)
    }

    fun closeTrackInfoPanel() {
        _state.update { it.copy(trackInfoPanel = null) }
    }

    fun onTrackTitleClick(track: Track) {
        val albumId = track.albumId?.takeIf { it.isNotBlank() }
        if (albumId == null) {
            openTrackInfoPanel(track)
            return
        }
        val albumTarget = ApiTarget.album(albumId)
        val curRoute = _state.value.route
        val isAlbumAlreadyOpen = curRoute is AppRoute.ListPage && curRoute.target == albumTarget
        if (isAlbumAlreadyOpen) {
            openTrackInfoPanel(track)
        } else {
            _state.update { it.copy(player = it.player.copy(fullscreenOpen = false, sidePanel = PlayerSidePanel.None)) }
            openTarget(albumTarget, track.albumTitle)
        }
    }

    private fun loadTrackInfoPanelData(track: Track) {
        scope.launch {
            val albumDeferred = async {
                track.albumId?.takeIf { it.isNotBlank() }?.let { api.album(it).getOrNull() }
            }
            val lyricsDeferred = async {
                val cur = _state.value.player
                if (cur.currentTrack?.id == track.id && cur.lyrics != null) cur.lyrics else loadLyricsForTrack(track)
            }
            val similarDeferred = async {
                val cur = _state.value.player
                if (cur.currentTrack?.id == track.id && cur.similarTracks.isNotEmpty()) cur.similarTracks else api.similarTracks(
                    track.id
                ).getOrNull().orEmpty()
            }
            val infoDeferred = async { api.trackFullInfo(track.id, track.albumId).getOrNull() }
            val creditsDeferred = async { api.trackCredits(track.id).getOrNull().orEmpty() }

            val albumPair = albumDeferred.await()
            val lyrics = lyricsDeferred.await()
            val similar = similarDeferred.await()
            val info = infoDeferred.await()
            val credits = creditsDeferred.await()

            _state.update { st ->
                val panel = st.trackInfoPanel
                if (panel != null && panel.track.id == track.id) {
                    st.copy(
                        trackInfoPanel = panel.copy(
                            album = albumPair?.first,
                            albumTrackCount = albumPair?.second?.size ?: 0,
                            lyrics = lyrics,
                            similarTracks = similar,
                            info = info,
                            credits = credits,
                            loading = false,
                        ),
                    )
                } else {
                    st
                }
            }
        }
    }

    private suspend fun loadLyricsForTrack(
        track: Track,
        requestClass: RequestClass = RequestClass.Catalog,
    ): Lyrics? {
        val uid = _state.value.uid
        val cachedLyrics = withContext(ioDispatcher) {
            OfflineMusicStore.trackLyrics(track.id, uid)
        }
        cachedLyrics?.toLyrics()?.takeIf { it.hasMeaningfulContent() }?.let { offline ->
            return applyCachedAiSyncedLyricsIfAvailable(track.id, offline)
        }
        if (_state.value.offlineMode || !_state.value.networkAvailable) return null
        val lyricsResult = api.lyricsFor(track, requestClass = requestClass)
        val err = lyricsResult.exceptionOrNull()
        if (err is CancellationException) throw err
        val lyrics = lyricsResult.getOrNull() ?: return null
        val enriched = applyCachedAiSyncedLyricsIfAvailable(track.id, lyrics)
        if (enriched.hasMeaningfulContent()) {
            withContext(ioDispatcher) {
                if (OfflineMusicStore.isDownloaded(track.id, uid)) {
                    OfflineMusicStore.updateTrackLyrics(
                        trackId = track.id,
                        lyrics = OfflineLyricsData.fromLyrics(enriched),
                        accountUid = uid,
                    )
                }
            }
        }
        return enriched
    }

    private suspend fun applyCachedAiSyncedLyricsIfAvailable(trackId: String, lyrics: Lyrics): Lyrics {
        if (lyrics.hasMeaningfulSyncedLyrics()) return lyrics
        if (lyrics.text.none { com.yawave.app.network.model.isMeaningfulLyricLine(it) }) return lyrics
        val cached = withContext(ioDispatcher) {
            com.yawave.app.lyrics.LyricsModelManager.loadCachedSyncedLyrics(trackId, lyrics.text, lyrics.writers)
        }
        return cached ?: lyrics
    }

    internal fun loadTrackAbout(track: Track) {
        scope.launch {
            val info = api.trackFullInfo(track.id, track.albumId).getOrNull()
            val credits = api.trackCredits(track.id).getOrNull().orEmpty()
            _state.update { st ->
                val modal = st.activeModal
                if (modal is ActiveModal.TrackAbout && modal.track.id == track.id) {
                    st.copy(activeModal = modal.copy(info = info, credits = credits, loading = false))
                } else {
                    st
                }
            }
        }
    }

    // ---------- Likes, Dislikes, Pins ----------

    // ---------- Likes, Dislikes, Pins & Collection (delegated to LibraryController) ----------

    fun toggleLike(track: Track) = libraryController.toggleLike(track)
    fun toggleDislike(track: Track) = libraryController.toggleDislike(track)
    fun togglePin(target: String) = libraryController.togglePin(target)
    fun toggleLikeAlbum(album: Album) = libraryController.toggleLikeAlbum(album)
    fun toggleLikePlaylist(playlist: Playlist) = libraryController.toggleLikePlaylist(playlist)
    fun toggleLikeArtist(artistId: String, artistName: String = "") =
        libraryController.toggleLikeArtist(artistId, artistName)

    fun toggleDislikeArtist(artistId: String, artistName: String = "") =
        libraryController.toggleDislikeArtist(artistId, artistName)

    fun playTrailer(path: String, fallbackTitle: String = strings.trailer) =
        libraryController.playTrailer(path, fallbackTitle)

    fun openMobileTrailer(
        path: String,
        headerTitle: String,
        entityTitle: String,
        coverUrl: String?,
        fullTracks: List<Track> = emptyList(),
        fullSourceTitle: String = entityTitle,
        fullSourceHeader: String = "",
    ) = libraryController.openMobileTrailer(
        path = path,
        headerTitle = headerTitle,
        entityTitle = entityTitle,
        coverUrl = coverUrl,
        fullTracks = fullTracks,
        fullSourceTitle = fullSourceTitle,
        fullSourceHeader = fullSourceHeader,
    )

    fun playTrailerTrack(index: Int) = libraryController.playTrailerTrack(index)
    fun toggleTrailerPlayPause() = libraryController.toggleTrailerPlayPause()
    fun closeTrailerSheet() = libraryController.closeTrailerSheet()
    fun listenFullFromTrailer() = libraryController.listenFullFromTrailer()
    fun loadCollection() = libraryController.loadCollection()
    fun selectCollectionPlaylistTab(index: Int) = libraryController.selectCollectionPlaylistTab(index)
    fun selectCollectionAlbumTab(index: Int) = libraryController.selectCollectionAlbumTab(index)
    fun startTrackWave(track: Track) = libraryController.startTrackWave(track)
    fun addTrackToPlaylist(track: Track, playlist: Playlist) = libraryController.addTrackToPlaylist(track, playlist)
    fun addTracksToPlaylist(tracks: List<Track>, playlist: Playlist) =
        libraryController.addTracksToPlaylist(tracks, playlist)

    fun createNewPlaylist(title: String) = libraryController.createNewPlaylist(title)
    fun editPlaylist(uid: String, kind: String, title: String, description: String) =
        libraryController.editPlaylist(uid, kind, title, description)

    fun deleteUserPlaylist(uid: String, kind: String) = libraryController.deleteUserPlaylist(uid, kind)

    fun startSleepTimer(minutes: Int, endOfTrack: Boolean) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (endOfTrack) {
            _state.update {
                it.copy(
                    player = it.player.copy(
                        sleepTimerEndOfTrack = true,
                        sleepTimerRemainingSec = null,
                    ),
                )
            }
            showToast(strings.sleepTimerActiveEndOfTrack)
            return
        }
        val clampedMinutes = minutes.coerceIn(1, 180)
        val totalSec = clampedMinutes * 60
        _state.update {
            it.copy(
                player = it.player.copy(
                    sleepTimerEndOfTrack = false,
                    sleepTimerRemainingSec = totalSec,
                ),
            )
        }
        showToast(strings.sleepTimerSetMinutes(clampedMinutes))
        sleepTimerJob = scope.launch {
            var remaining = totalSec
            while (remaining > 0) {
                delay(1000L)
                remaining--
                _state.update { it.copy(player = it.player.copy(sleepTimerRemainingSec = remaining)) }
            }
            pause()
            _state.update {
                it.copy(
                    player = it.player.copy(
                        sleepTimerEndOfTrack = false,
                        sleepTimerRemainingSec = null,
                    ),
                )
            }
            sleepTimerJob = null
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        val hadTimer = _state.value.player.sleepTimerEndOfTrack || _state.value.player.sleepTimerRemainingSec != null
        _state.update {
            it.copy(
                player = it.player.copy(
                    sleepTimerEndOfTrack = false,
                    sleepTimerRemainingSec = null,
                ),
            )
        }
        if (hadTimer) {
            showToast(strings.sleepTimerCancelled)
        }
    }

    fun cachedArtistBrief(artistId: String): ArtistFull? =
        if (artistId.isBlank()) null else artistBriefCache.value[artistId]

    suspend fun fetchArtistBrief(
        artistId: String,
        requestClass: RequestClass = RequestClass.Catalog,
    ): ArtistFull? {
        if (artistId.isBlank()) return null
        artistBriefCache.value[artistId]?.let { return it }
        if (_state.value.offlineMode || !_state.value.networkAvailable) return null

        var isOwner = false
        val deferred: CompletableDeferred<ArtistFull?> = artistBriefLock.withLock {
            artistBriefCache.value[artistId]?.let { return it }
            if (artistId in artistBriefMissingCache) return null
            val existing = inFlightArtistBriefs[artistId]
            if (existing != null) {
                existing
            } else {
                isOwner = true
                CompletableDeferred<ArtistFull?>().also { inFlightArtistBriefs[artistId] = it }
            }
        }

        if (!isOwner) {
            return deferred.await()
        }

        try {
            val result = api.artistBrief(artistId, requestClass = requestClass)
            val err = result.exceptionOrNull()
            if (err is CancellationException) throw err
            val loaded = result.getOrNull()?.let { (artist, listeners) ->
                ArtistFull(
                    id = artist.id,
                    name = artist.name,
                    cover = artist.cover,
                    color = artist.color,
                    listeners = listeners,
                )
            }
            if (loaded != null) {
                artistBriefCache.update { current ->
                    val next = LinkedHashMap(current)
                    next.remove(artistId)
                    while (next.size >= 256) {
                        val oldest = next.keys.firstOrNull() ?: break
                        next.remove(oldest)
                    }
                    next[artistId] = loaded
                    next
                }
            } else if (err !is ApiProtectionException && !_state.value.offlineMode && _state.value.networkAvailable) {
                artistBriefLock.withLock {
                    artistBriefMissingCache.remove(artistId)
                    while (artistBriefMissingCache.size >= 256) {
                        val oldest = artistBriefMissingCache.firstOrNull() ?: break
                        artistBriefMissingCache.remove(oldest)
                    }
                    artistBriefMissingCache.add(artistId)
                }
            }
            deferred.complete(loaded)
            return loaded
        } catch (e: CancellationException) {
            deferred.complete(null)
            throw e
        } catch (_: Throwable) {
            deferred.complete(null)
            return null
        } finally {
            withContext(NonCancellable) {
                artistBriefLock.withLock {
                    if (inFlightArtistBriefs[artistId] === deferred) {
                        inFlightArtistBriefs.remove(artistId)
                    }
                }
            }
        }
    }

    private suspend fun fetchCoverBytesCached(coverUrl: String): ByteArray? {
        if (coverUrl.isBlank()) return null
        coverBytesCacheLock.withLock {
            val hit = coverBytesCache.remove(coverUrl)
            if (hit != null) {
                coverBytesCache[coverUrl] = hit
                return hit
            }
        }
        val fetched = api.fetchBytes(coverUrl).getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        coverBytesCacheLock.withLock {
            coverBytesCache.remove(coverUrl)
            while (coverBytesCache.size >= 64) {
                val oldest = coverBytesCache.keys.firstOrNull() ?: break
                coverBytesCache.remove(oldest)
            }
            coverBytesCache[coverUrl] = fetched
        }
        return fetched
    }

    // ---------- Pages & Search (delegated to PagesController) ----------

    fun loadSearchLanding() = pagesController.loadSearchLanding()
    fun loadSearchHistory() = pagesController.loadSearchHistory()
    fun recordSearchClick(
        blockType: String,
        rawId: String,
        clickType: String = "navigate",
        blockPosition: Int = 0,
        position: Int = 0,
        track: Track? = null,
        card: Card? = null,
    ) = pagesController.recordSearchClick(blockType, rawId, clickType, blockPosition, position, track, card)

    fun selectSearchTab(index: Int) = pagesController.selectSearchTab(index)
    fun updateSearchQuery(query: String) = pagesController.updateSearchQuery(query)
    fun updateListFilter(query: String) = pagesController.updateListFilter(query)
    internal fun loadListPage(target: String, fallbackTitle: String) =
        pagesController.loadListPage(target, fallbackTitle)

    fun playArtist(artistId: String, artistName: String = "") = pagesController.playArtist(artistId, artistName)
    internal fun loadArtist(id: String) = pagesController.loadArtist(id)
    fun loadArtistFamiliar(artistId: String, artistName: String = "") =
        pagesController.loadArtistFamiliar(artistId, artistName)

    internal fun loadMyArtists() = pagesController.loadMyArtists()
    fun loadLanding(skeletonId: String) = pagesController.loadLanding(skeletonId)
    fun selectLandingTab(skeletonId: String, tabIndex: Int) = pagesController.selectLandingTab(skeletonId, tabIndex)
    fun openNonMusicPodcasts() = pagesController.openNonMusicPodcasts()
    internal fun loadCollectionSection(block: String, title: String) =
        pagesController.loadCollectionSection(block, title)

    internal fun loadChart() = pagesController.loadChart()
    internal fun loadHistory() = pagesController.loadHistory()
    fun selectHistoryDay(index: Int) = pagesController.selectHistoryDay(index)

    // ---------- Offline Downloads ----------

    fun refreshOfflineDownloads() {
        offlineRefreshCoalesceJob?.cancel()
        offlineRefreshCoalesceJob = null
        lastOfflineRefreshMs = currentEpochMillis()
        val uid = _state.value.uid
        val likedTrackIds = _state.value.likedTrackIds
        val likesTitle = strings.likesTitle
        if (isImmediatePersistenceScope) {
            val snapshot = buildOfflineDownloadsSnapshot(
                entries = OfflineMusicStore.loadIndex(uid),
                collections = OfflineCollectionsStore.load(uid),
                likedTrackIds = likedTrackIds,
                likesTitle = likesTitle,
            )
            applyOfflineDownloadsSnapshot(snapshot)
            return
        }
        scope.launch {
            val snapshot = withContext(ioDispatcher) {
                buildOfflineDownloadsSnapshot(
                    entries = OfflineMusicStore.loadIndex(uid),
                    collections = OfflineCollectionsStore.load(uid),
                    likedTrackIds = likedTrackIds,
                    likesTitle = likesTitle,
                )
            }
            if (!released && _state.value.uid == uid) {
                applyOfflineDownloadsSnapshot(snapshot)
            }
        }
    }

    private fun scheduleDebouncedOfflineRefresh() {
        if (isImmediatePersistenceScope) {
            refreshOfflineDownloads()
            return
        }
        val nowMs = currentEpochMillis()
        val elapsed = nowMs - lastOfflineRefreshMs
        if (elapsed >= 1_500L && offlineRefreshCoalesceJob?.isActive != true) {
            refreshOfflineDownloads()
            return
        }
        if (offlineRefreshCoalesceJob?.isActive == true) return
        val waitMs = (1_500L - elapsed).coerceAtLeast(100L)
        offlineRefreshCoalesceJob = scope.launch {
            delay(waitMs)
            if (!released) {
                refreshOfflineDownloads()
            }
        }
    }

    private class OfflineDownloadsSnapshot(
        val entries: List<OfflineTrackMeta>,
        val tracks: List<Track>,
        val ids: Set<String>,
        val totalBytes: Long,
        val playlists: List<com.yawave.app.network.OfflinePlaylistMeta>,
        val albums: List<OfflineAlbumMeta>,
        val artists: List<com.yawave.app.network.OfflineArtistSummary>,
        val savedArtists: List<OfflineArtistMeta>,
    )

    private fun buildOfflineDownloadsSnapshot(
        entries: List<OfflineTrackMeta>,
        collections: OfflineCollectionsIndex,
        likedTrackIds: Set<String>,
        likesTitle: String,
    ): OfflineDownloadsSnapshot {
        val tracks = entries.map(OfflineTrackMeta::toTrack)
        val ids = entries.mapTo(LinkedHashSet()) { it.id }
        val totalBytes = entries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val playlists = buildDownloadedPlaylists(
            metas = entries,
            savedPlaylists = collections.playlists,
            likedTrackIds = likedTrackIds,
            likesTitle = likesTitle,
        )
        val albums = buildDownloadedAlbums(
            metas = entries,
            savedAlbums = collections.albums,
        )
        val artists = buildDownloadedArtists(
            metas = entries,
            savedArtists = collections.artists,
            downloadedAlbums = albums,
        )
        return OfflineDownloadsSnapshot(
            entries = entries,
            tracks = tracks,
            ids = ids,
            totalBytes = totalBytes,
            playlists = playlists,
            albums = albums,
            artists = artists,
            savedArtists = collections.artists,
        )
    }

    private fun applyOfflineDownloads(
        entries: List<OfflineTrackMeta>,
        collections: OfflineCollectionsIndex,
    ) {
        applyOfflineDownloadsSnapshot(
            buildOfflineDownloadsSnapshot(
                entries = entries,
                collections = collections,
                likedTrackIds = _state.value.likedTrackIds,
                likesTitle = strings.likesTitle,
            ),
        )
    }

    private fun applyOfflineDownloadsSnapshot(snapshot: OfflineDownloadsSnapshot) {
        _state.update { st ->
            val updatedListPage = if (st.listPage.target == "offline") {
                st.listPage.copy(
                    title = strings.offlineDownloads,
                    subtitle = formatOfflineSubtitle(snapshot.tracks.size, snapshot.totalBytes),
                    tracks = snapshot.tracks,
                    loading = false,
                    error = null,
                )
            } else {
                st.listPage
            }
            st.copy(
                downloadedTracks = snapshot.tracks,
                downloadedTrackIds = snapshot.ids,
                downloadedTrackMetas = snapshot.entries,
                downloadedPlaylists = snapshot.playlists,
                downloadedAlbums = snapshot.albums,
                downloadedArtists = snapshot.artists,
                downloadedArtistMetas = snapshot.savedArtists,
                offlineSizeBytes = snapshot.totalBytes,
                listPage = updatedListPage,
            )
        }
    }

    internal fun rebuildDownloadedPlaylistsForLikes(
        preloadedPlaylists: List<OfflinePlaylistMeta>? = null,
    ) {
        val current = _state.value
        if (current.downloadedTrackMetas.isEmpty()) return
        if (preloadedPlaylists != null || isImmediatePersistenceScope) {
            val savedPlaylists = preloadedPlaylists ?: OfflineCollectionsStore.load(current.uid).playlists
            applyRebuiltDownloadedPlaylistsForLikes(savedPlaylists)
            return
        }
        val uid = current.uid
        scope.launch {
            val savedPlaylists = withContext(ioDispatcher) {
                OfflineCollectionsStore.load(uid).playlists
            }
            if (!released && _state.value.uid == uid) {
                applyRebuiltDownloadedPlaylistsForLikes(savedPlaylists)
            }
        }
    }

    private fun applyRebuiltDownloadedPlaylistsForLikes(savedPlaylists: List<OfflinePlaylistMeta>) {
        val likesTitle = strings.likesTitle
        _state.update { st ->
            if (st.downloadedTrackMetas.isEmpty()) return@update st
            st.copy(
                downloadedPlaylists = buildDownloadedPlaylists(
                    metas = st.downloadedTrackMetas,
                    savedPlaylists = savedPlaylists,
                    likedTrackIds = st.likedTrackIds,
                    likesTitle = likesTitle,
                ),
            )
        }
    }

    internal fun formatOfflineSubtitle(trackCount: Int, totalBytes: Long): String {
        val countText = strings.tracksCount(trackCount)
        if (totalBytes <= 0L) return countText
        val mbTenths = ((totalBytes * 10L) / (1024L * 1024L)).coerceAtLeast(1L)
        val mbText = "${mbTenths / 10}.${mbTenths % 10} MB"
        return "$countText • $mbText"
    }

    internal fun formatStorageSummary(
        breakdown: AppStorageBreakdown,
        downloadedCount: Int,
        offlineSizeBytes: Long,
    ): String {
        if (breakdown.scanned && breakdown.totalBytes > 0L) {
            return formatStorageSizeBytes(breakdown.totalBytes)
        }
        return formatOfflineSubtitle(downloadedCount, offlineSizeBytes)
    }

    private data class OfflineDownloadRequest(
        val track: Track,
        var automatic: Boolean = false,
        var owner: OfflineTrackOwner = if (automatic) OfflineTrackOwner.AutoWave else OfflineTrackOwner.Manual,
    )

    private fun isAutoDownloadEnabled(st: AppUiState = _state.value): Boolean =
        !api.protectionGuard.isBlocked(RequestClass.BackgroundAuto) &&
            (st.autoDownloadListened || st.offlineWaveSettings.autoLikesEnabled)

    private fun likedAutoDownloadOwner(st: AppUiState = _state.value): OfflineTrackOwner =
        if (st.offlineWaveSettings.autoLikesEnabled && !st.autoDownloadListened) {
            OfflineTrackOwner.AutoLikes
        } else {
            OfflineTrackOwner.AutoWave
        }

    private fun isTrackLiked(trackId: String, likedIds: Set<String>): Boolean =
        trackId in likedIds || trackId.substringBefore(':') in likedIds

    internal fun onTrackLikedForAutoDownload(track: Track) {
        val st = _state.value
        if (!st.offlineMode &&
            st.networkAvailable &&
            !st.player.trailerMode &&
            isAutoDownloadEnabled(st) &&
            !OfflineMusicStore.isDownloaded(track.id, st.uid)
        ) {
            enqueueTrackDownload(
                track = track,
                automatic = true,
                prioritize = (st.player.currentTrack?.id == track.id),
                owner = likedAutoDownloadOwner(st),
            )
        }
    }

    private fun autoDownloadFinishedTrack() {
        val st = _state.value
        if (api.protectionGuard.isBlocked(RequestClass.BackgroundAuto) ||
            !st.autoDownloadListened ||
            st.offlineMode ||
            !st.networkAvailable ||
            st.player.trailerMode
        ) return
        val track = st.player.currentTrack ?: return
        enqueueTrackDownload(track, automatic = true)
    }

    private val offlineDownloadQueue = ArrayDeque<OfflineDownloadRequest>()
    private val activeDownloadJobs = LinkedHashMap<String, Job>()
    private val activeDownloadRequests = LinkedHashMap<String, OfflineDownloadRequest>()
    private val artistDownloadPrepareJobs = LinkedHashMap<String, Job>()
    private val retryableFailedRequests = LinkedHashMap<String, OfflineDownloadRequest>()
    private val downloadSpeedLimiter = DownloadSpeedLimiter()
    private fun maxConcurrentDownloads(): Int =
        api.protectionGuard.maxConcurrentDownloads(_state.value.maxParallelDownloads)

    internal fun onAudioQualityChangedForDownloads() {
        pumpOfflineDownloads()
    }
    private var isPumpingDownloads: Boolean = false
    private var offlineBatchTotal: Int = 0
    private var offlineBatchSaved: Int = 0
    private var offlineBatchFailed: Int = 0
    private var offlineBatchHasManualDownloads: Boolean = false
    private var lastCompletedDownloadTitle: String = ""
    private var lastCompletedDownloadArtist: String = ""
    private var pendingQueuePersistJob: Job? = null
    @Volatile
    private var pendingPersistGeneration: Long = 0L
    private var offlineRefreshCoalesceJob: Job? = null
    private var lastOfflineRefreshMs: Long = 0L
    private var lastBridgeUpdateMs: Long = 0L
    private var lastBridgeProgress: Float = -1f
    private var lastBridgeTrackId: String? = null
    private var lastBridgeActive: Boolean = false

    private fun notifyOfflineDownloadBridge(isActive: Boolean, force: Boolean = false) {
        val manualActive = activeDownloadRequests.values.any { !it.automatic } ||
            offlineDownloadQueue.any { !it.automatic } ||
            offlineBatchHasManualDownloads
        if (isActive && !manualActive) {
            if (lastBridgeActive) {
                notifyOfflineDownloadBridge(isActive = false, force = true)
            }
            return
        }
        val activeCount = activeDownloadJobs.size
        val completedCount = offlineBatchSaved
        val totalCount = offlineBatchTotal.coerceAtLeast(completedCount + activeCount)
        val currentTrack = activeDownloadRequests.values.firstOrNull { !it.automatic }?.track
            ?: offlineDownloadQueue.firstOrNull { !it.automatic }?.track
            ?: activeDownloadRequests.values.firstOrNull()?.track
            ?: offlineDownloadQueue.firstOrNull()?.track
        val currentTrackTitle = when {
            currentTrack != null -> currentTrack.title
            !isActive -> lastCompletedDownloadTitle
            else -> ""
        }
        val currentTrackArtist = when {
            currentTrack != null -> currentTrack.artists.ifBlank { currentTrack.artistList.joinToString(", ") { it.name } }
            !isActive -> lastCompletedDownloadArtist
            else -> ""
        }
        val overallProgress = if (!isActive) {
            if (completedCount > 0) 1f else 0f
        } else if (totalCount > 0) {
            val progressMap = _downloadProgress.value
            val inFlightProgress = activeDownloadJobs.keys.sumOf { id ->
                (progressMap[id] ?: 0f).coerceIn(0f, 1f).toDouble()
            }.toFloat()
            ((completedCount + offlineBatchFailed + inFlightProgress) / totalCount.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val nowMs = currentEpochMillis()
        val currentTrackId = currentTrack?.id
        if (!force && isActive && lastBridgeActive) {
            val delta = kotlin.math.abs(overallProgress - lastBridgeProgress)
            val elapsed = nowMs - lastBridgeUpdateMs
            if (elapsed < 400L && overallProgress < 1f && currentTrackId == lastBridgeTrackId) {
                return
            }
            if (delta < 0.01f && elapsed < 1_000L && currentTrackId == lastBridgeTrackId) {
                return
            }
        }
        if (!force && !isActive && !lastBridgeActive) {
            return
        }
        lastBridgeUpdateMs = nowMs
        lastBridgeProgress = overallProgress
        lastBridgeTrackId = currentTrackId
        lastBridgeActive = isActive
        OfflineDownloadBridge.updateProgress(
            activeCount = activeCount,
            completedCount = completedCount,
            totalCount = totalCount,
            overallProgress = overallProgress,
            currentTrackTitle = currentTrackTitle,
            currentTrackArtist = currentTrackArtist,
            isActive = isActive,
        )
    }

    fun setDownloadSpeedLimitKbps(kbps: Int) {
        val clamped = kbps.coerceAtLeast(0)
        _state.update { it.copy(downloadSpeedLimitKbps = clamped) }
        persistSettingsNow()
        scope.launch { downloadSpeedLimiter.reset() }
    }

    fun setMaxParallelDownloads(limit: Int) {
        val clamped = (if (limit <= 0) 2 else limit).coerceIn(1, 4)
        _state.update { it.copy(maxParallelDownloads = clamped) }
        persistSettingsNow()
        pumpOfflineDownloads()
    }

    private fun pendingDownloadRequests(): List<OfflineDownloadRequest> {
        val downloadedIds = _state.value.downloadedTrackIds
        val uid = _state.value.uid
        return buildList {
            addAll(activeDownloadRequests.values)
            addAll(offlineDownloadQueue)
            addAll(retryableFailedRequests.values)
        }.filter {
            it.track.id.isNotBlank() &&
                it.track.id !in downloadedIds &&
                (!isImmediatePersistenceScope || uid.isBlank() || !OfflineMusicStore.isDownloaded(it.track.id, uid))
        }.distinctBy { it.track.id }
    }

    private fun savePendingTracksAsync(
        tracks: List<Track>,
        automaticTrackIds: Set<String> = emptySet(),
        debounceMs: Long = 0L,
    ) {
        val gen = ++pendingPersistGeneration
        if (isTestScope) {
            OfflineCollectionsStore.savePendingTracks(
                tracks = tracks,
                automaticTrackIds = automaticTrackIds,
            )
            return
        }
        val previousJob = pendingQueuePersistJob
        pendingQueuePersistJob = scope.launch(ioDispatcher) {
            previousJob?.cancelAndJoin()
            ensureActive()
            if (debounceMs > 0L && tracks.isNotEmpty()) {
                delay(debounceMs)
            }
            if (pendingPersistGeneration != gen) return@launch
            OfflineCollectionsStore.savePendingTracks(
                tracks = tracks,
                automaticTrackIds = automaticTrackIds,
            )
        }
    }

    private fun persistPendingDownloadQueue() {
        val remaining = pendingDownloadRequests()
        savePendingTracksAsync(
            tracks = remaining.map { it.track },
            automaticTrackIds = remaining.filter { it.automatic }.mapTo(HashSet()) { it.track.id },
            debounceMs = if (remaining.isEmpty()) 0L else 500L,
        )
    }

    fun resumePendingOfflineDownloads() {
        val st = _state.value
        if (st.offlineMode || !st.networkAvailable || st.uid.isBlank()) return
        resumePendingOfflineDownloads(
            persisted = OfflineCollectionsStore.load().pendingTracks,
            downloadedIds = null,
        )
    }

    private fun resumePendingOfflineDownloads(
        persisted: List<OfflinePendingTrack>,
        downloadedIds: Set<String>?,
    ) {
        val st = _state.value
        if (st.offlineMode || !st.networkAvailable || st.uid.isBlank()) return
        val alreadyQueued = offlineDownloadQueue.mapTo(HashSet()) { it.track.id }
        val retryableToResume = retryableFailedRequests.values.filter { req ->
            val alreadyDownloaded = if (downloadedIds != null) {
                req.track.id in downloadedIds
            } else {
                OfflineMusicStore.isDownloaded(req.track.id, st.uid)
            }
            req.track.id.isNotBlank() &&
                !alreadyDownloaded &&
                req.track.id !in activeDownloadJobs &&
                req.track.id !in alreadyQueued
        }
        retryableFailedRequests.clear()
        retryableToResume.forEach { req ->
            offlineDownloadQueue.addLast(req)
            alreadyQueued += req.track.id
        }
        if (persisted.isEmpty() && retryableToResume.isEmpty()) {
            if (offlineDownloadQueue.isNotEmpty() && activeDownloadJobs.size < maxConcurrentDownloads()) {
                pumpOfflineDownloads()
            }
            return
        }
        val toResume = persisted.filter { t ->
            val alreadyDownloaded = if (downloadedIds != null) {
                t.id in downloadedIds
            } else {
                OfflineMusicStore.isDownloaded(t.id, st.uid)
            }
            t.id.isNotBlank() &&
                !alreadyDownloaded &&
                t.id !in activeDownloadJobs &&
                t.id !in alreadyQueued
        }.distinctBy { it.id }
        if (toResume.isEmpty() && retryableToResume.isEmpty()) {
            if (activeDownloadJobs.isEmpty() && offlineDownloadQueue.isEmpty()) {
                savePendingTracksAsync(emptyList())
            } else if (offlineDownloadQueue.isNotEmpty() && activeDownloadJobs.size < maxConcurrentDownloads()) {
                pumpOfflineDownloads()
            }
            return
        }
        toResume.forEach { offlineDownloadQueue.addLast(OfflineDownloadRequest(it.toTrack(), it.automatic)) }
        offlineBatchHasManualDownloads =
            offlineBatchHasManualDownloads ||
                retryableToResume.any { !it.automatic } ||
                toResume.any { !it.automatic }
        offlineBatchTotal += toResume.size
        pumpOfflineDownloads()
    }

    fun resumeManualOfflineDownloads() {
        resumePendingOfflineDownloads(persisted = emptyList(), downloadedIds = null)
    }

    fun cancelAllOfflineDownloads() {
        val allIds = (activeDownloadJobs.keys + offlineDownloadQueue.map { it.track.id }).distinct()
        if (allIds.isNotEmpty()) {
            cancelDownloadsForTracks(allIds)
        } else {
            savePendingTracksAsync(emptyList())
            notifyOfflineDownloadBridge(isActive = false, force = true)
        }
    }

    private fun syncDownloadQueueState() {
        val activeIds = activeDownloadJobs.keys.toSet()
        val queuedIds = offlineDownloadQueue.mapTo(HashSet()) { it.track.id }
        _state.update {
            it.copy(
                downloadingTrackIds = activeIds,
                queuedDownloadTrackIds = queuedIds,
            )
        }
        persistPendingDownloadQueue()
    }

    private fun markDownloadsManual(trackIds: Set<String>, persistQueue: Boolean = true): Boolean {
        if (trackIds.isEmpty()) return false
        val promoted = (offlineDownloadQueue + activeDownloadRequests.values + retryableFailedRequests.values)
            .filter { it.automatic && it.track.id in trackIds }
        promoted.forEach {
            it.automatic = false
            it.owner = OfflineTrackOwner.Manual
            offlineBatchHasManualDownloads = true
        }
        if (persistQueue && promoted.isNotEmpty()) persistPendingDownloadQueue()
        val uid = _state.value.uid
        if (isImmediatePersistenceScope) {
            OfflineMusicStore.addOwnerBatch(trackIds, OfflineTrackOwner.Manual, uid)
        } else {
            val idsCopy = trackIds.toSet()
            scope.launch(ioDispatcher) {
                OfflineMusicStore.addOwnerBatch(idsCopy, OfflineTrackOwner.Manual, uid)
            }
        }
        return promoted.isNotEmpty()
    }

    fun downloadTrack(track: Track) = enqueueTrackDownload(track, automatic = false)

    private fun enqueueTrackDownload(
        track: Track,
        automatic: Boolean,
        prioritize: Boolean = false,
        owner: OfflineTrackOwner = if (automatic) OfflineTrackOwner.AutoWave else OfflineTrackOwner.Manual,
    ) {
        val trackId = track.id
        if (trackId.isBlank()) return
        if (!automatic) markDownloadsManual(setOf(trackId))
        val uid = _state.value.uid
        if (trackId in _state.value.downloadedTrackIds || OfflineMusicStore.isDownloaded(trackId, uid)) {
            val ownerToAdd = if (!automatic) OfflineTrackOwner.Manual else owner
            if (isImmediatePersistenceScope) {
                OfflineMusicStore.addOwner(trackId, ownerToAdd, uid)
                refreshOfflineDownloads()
            } else {
                scope.launch {
                    withContext(ioDispatcher) {
                        OfflineMusicStore.addOwner(trackId, ownerToAdd, uid)
                    }
                    if (!released && _state.value.uid == uid) {
                        refreshOfflineDownloads()
                    }
                }
            }
            if (!automatic) showToast(strings.offlineSavedToast)
            return
        }
        if (trackId in activeDownloadJobs) {
            return
        }
        val existingIdx = offlineDownloadQueue.indexOfFirst { it.track.id == trackId }
        if (existingIdx >= 0) {
            val existing = offlineDownloadQueue[existingIdx]
            if (existing.automatic && owner == OfflineTrackOwner.AutoLikes) {
                existing.owner = owner
            }
            if (prioritize && existingIdx > 0) {
                offlineDownloadQueue.removeAt(existingIdx)
                offlineDownloadQueue.addFirst(existing)
            }
            return
        }
        val retryableExisting = retryableFailedRequests.remove(trackId)
        if (retryableExisting != null) {
            if (!automatic) {
                retryableExisting.automatic = false
                retryableExisting.owner = OfflineTrackOwner.Manual
                offlineBatchHasManualDownloads = true
            } else if (retryableExisting.automatic && owner == OfflineTrackOwner.AutoLikes) {
                retryableExisting.owner = owner
            }
            if (prioritize) {
                offlineDownloadQueue.addFirst(retryableExisting)
            } else {
                offlineDownloadQueue.addLast(retryableExisting)
            }
            pumpOfflineDownloads()
            return
        }
        val req = OfflineDownloadRequest(track, automatic, owner)
        if (prioritize) {
            offlineDownloadQueue.addFirst(req)
        } else {
            offlineDownloadQueue.addLast(req)
        }
        offlineBatchHasManualDownloads = offlineBatchHasManualDownloads || !automatic
        offlineBatchTotal++
        pumpOfflineDownloads()
    }

    fun downloadTracks(
        tracks: List<Track>,
        playlistMeta: OfflinePlaylistMeta? = null,
        albumMeta: OfflineAlbumMeta? = null,
        showToast: Boolean = true,
    ) {
        val nowMs = currentEpochMillis()
        val resolvedPlaylistMeta = playlistMeta?.let {
            it.copy(savedAtMs = if (it.savedAtMs > 0L) it.savedAtMs else nowMs)
        }
        val resolvedAlbumMeta = albumMeta?.let {
            it.copy(savedAtMs = if (it.savedAtMs > 0L) it.savedAtMs else nowMs)
        }
        val trackIds = tracks.mapNotNullTo(HashSet()) { it.id.takeIf(String::isNotBlank) }
        val alreadyQueued = offlineDownloadQueue.mapTo(HashSet()) { it.track.id }
        val pending = tracks.filter { t ->
            t.id.isNotBlank() &&
                    t.id !in _state.value.downloadedTrackIds &&
                    t.id !in activeDownloadJobs &&
                    t.id !in alreadyQueued
        }.distinctBy { it.id }
        val promoted = markDownloadsManual(trackIds, persistQueue = false)
        if (pending.isNotEmpty()) {
            pending.forEach {
                retryableFailedRequests.remove(it.id)
                offlineDownloadQueue.addLast(OfflineDownloadRequest(it))
            }
            offlineBatchHasManualDownloads = true
            offlineBatchTotal += pending.size
        }
        val hasCollectionMeta = resolvedPlaylistMeta != null || resolvedAlbumMeta != null
        val shouldUpsert = hasCollectionMeta || pending.isNotEmpty() || promoted
        if (shouldUpsert) {
            val uid = _state.value.uid
            val allPending = pendingDownloadRequests()
            val pendingTracks = allPending.map { it.track }
            val autoIds = allPending.filter { it.automatic }.mapTo(HashSet()) { it.track.id }
            if (isTestScope) {
                pendingPersistGeneration++
                pendingQueuePersistJob?.cancel()
                pendingQueuePersistJob = null
                OfflineCollectionsStore.upsertCollectionAndPendingTracks(
                    playlistMeta = resolvedPlaylistMeta,
                    albumMeta = resolvedAlbumMeta,
                    accountUid = uid,
                    tracks = pendingTracks,
                    automaticTrackIds = autoIds,
                )
            } else {
                val refreshAfterUpsert = pending.isEmpty()
                if (hasCollectionMeta) {
                    // Persist collection metadata independently on a non-cancellable path so
                    // subsequent pending-queue writes can never cancel or drop playlist/album metadata.
                    scope.launch {
                        withContext(NonCancellable + ioDispatcher) {
                            OfflineCollectionsStore.upsertCollection(
                                playlistMeta = resolvedPlaylistMeta,
                                albumMeta = resolvedAlbumMeta,
                                accountUid = uid,
                            )
                        }
                        if (refreshAfterUpsert && !released && _state.value.uid == uid) {
                            refreshOfflineDownloads()
                        }
                    }
                }
                if (pending.isNotEmpty() || promoted) {
                    savePendingTracksAsync(
                        tracks = pendingTracks,
                        automaticTrackIds = autoIds,
                    )
                }
                if (refreshAfterUpsert && !hasCollectionMeta && !released && _state.value.uid == uid) {
                    refreshOfflineDownloads()
                }
            }
        }
        if (pending.isEmpty()) {
            if (!shouldUpsert || isTestScope) {
                refreshOfflineDownloads()
            }
            if (showToast && tracks.none { it.id in activeDownloadJobs || it.id in alreadyQueued }) {
                showToast(strings.offlineSavedToast)
            }
            return
        }
        if (showToast) {
            showToast(strings.offlineBatchStarted(pending.size))
        }
        pumpOfflineDownloads()
    }

    private fun Card.albumIdOrNull(): String? =
        target.takeIf { it.startsWith("album:") }?.removePrefix("album:")?.trim()?.takeIf { it.isNotBlank() }

    fun downloadArtist(artist: ArtistFull) {
        val artistId = artist.id.trim()
        if (artistId.isBlank()) return
        val st = _state.value
        if (st.offlineMode || !st.networkAvailable) {
            val popularIds = artist.popular.mapNotNull { it.id.takeIf(String::isNotBlank) }
            val alreadySaved = st.downloadedArtistMetas.any { it.id == artistId }
            val allPopularDownloaded = popularIds.isNotEmpty() && popularIds.all { it in st.downloadedTrackIds }
            if (alreadySaved || allPopularDownloaded) {
                showToast(strings.offlineSavedToast)
            }
            return
        }
        if (artistDownloadPrepareJobs[artistId]?.isActive == true) return
        _state.update { it.copy(downloadingArtistIds = it.downloadingArtistIds + artistId) }
        val job = scope.launch {
            val selfJob = coroutineContext[Job]
            try {
                val nowMs = currentEpochMillis()
                val uid = _state.value.uid
                val coverUri = artist.cover?.takeIf { it.isNotBlank() }
                if (coverUri != null && OfflineMusicStore.localArtistCoverUri(artistId) == null) {
                    withContext(ioDispatcher) {
                        api.fetchBytes(pic(coverUri, 600)).getOrNull()?.let { bytes ->
                            OfflineMusicStore.saveArtwork(OfflineArtwork.artistKey(artistId), bytes)
                        }
                    }
                }
                ensureActive()

                val artistTracksResult = withContext(ioDispatcher) {
                    api.artistTracks(artistId)
                }
                val artistTracksFailedOrEmpty = artistTracksResult.isFailure || artistTracksResult.getOrNull().isNullOrEmpty()
                val fetchedArtistTracks = artistTracksResult.getOrNull().orEmpty().ifEmpty { artist.popular }
                ensureActive()

                val studioAlbumIds = artist.studio.mapNotNull { it.albumIdOrNull() }.distinct()
                val albumIds = artist.albums.mapNotNull { it.albumIdOrNull() }.distinct()
                val compilationAlbumIds = artist.compilations.mapNotNull { it.albumIdOrNull() }.distinct()
                val releaseAlbumId = artist.release?.albumIdOrNull()
                val allAlbumIds = (studioAlbumIds + albumIds + listOfNotNull(releaseAlbumId) + compilationAlbumIds).distinct()

                val albumResults = withContext(ioDispatcher) {
                    val collected = mutableListOf<Pair<OfflineAlbumMeta, List<Track>>>()
                    val chunkSize = api.requestConcurrencyLimit().coerceAtLeast(1)
                    for (chunk in allAlbumIds.chunked(chunkSize)) {
                        if (api.protectionGuard.isBlocked(RequestClass.Catalog)) break
                        val chunkResults = coroutineScope {
                            chunk.map { albumId ->
                                async {
                                    if (api.protectionGuard.isBlocked(RequestClass.Catalog)) return@async null
                                    val res = api.album(albumId).getOrNull() ?: return@async null
                                    val (alb, albTracks) = res
                                    val rawCover = alb.cover?.takeIf { it.isNotBlank() }
                                        ?: albTracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
                                    if (rawCover != null && OfflineMusicStore.localAlbumCoverUri(albumId) == null) {
                                        api.fetchBytes(pic(rawCover, 400)).getOrNull()?.let { bytes ->
                                            OfflineMusicStore.saveArtwork(OfflineArtwork.albumKey(albumId), bytes)
                                        }
                                    }
                                    val savedCover = OfflineMusicStore.localAlbumCoverUri(albumId) ?: rawCover.orEmpty()
                                    val meta = OfflineAlbumMeta(
                                        id = albumId,
                                        title = alb.title,
                                        artists = alb.artists.ifBlank { artist.name },
                                        year = alb.year,
                                        cover = savedCover,
                                        trackIds = albTracks.mapNotNull { it.id.takeIf(String::isNotBlank) }.distinct(),
                                        savedAtMs = nowMs,
                                        accountUid = uid,
                                    )
                                    meta to albTracks
                                }
                            }.mapNotNull { it.await() }
                        }
                        collected += chunkResults
                    }
                    collected
                }
                ensureActive()

                val albumMetas = albumResults.map { it.first }
                val albumTracks = albumResults.flatMap { it.second }
                val anyAlbumFailedOrEmpty = albumResults.size < allAlbumIds.size || albumResults.any { it.second.isEmpty() }
                val allTracks = (fetchedArtistTracks + albumTracks)
                    .filter { it.id.isNotBlank() }
                    .distinctBy { it.id }

                val savedArtistCover = OfflineMusicStore.localArtistCoverUri(artistId) ?: artist.cover
                val popularIds = artist.popular.mapNotNull { it.id.takeIf(String::isNotBlank) }.distinct()
                val allTrackIds = allTracks.map { it.id }
                val existingMeta = OfflineCollectionsStore.load(uid).artists.firstOrNull { it.id == artistId }
                val shouldPreserveExisting = existingMeta != null && (artistTracksFailedOrEmpty || anyAlbumFailedOrEmpty)
                val mergedPopularIds = if (shouldPreserveExisting) {
                    (popularIds + existingMeta.popularTrackIds).distinct()
                } else {
                    popularIds.ifEmpty { existingMeta?.popularTrackIds.orEmpty() }
                }
                val mergedTrackIds = if (shouldPreserveExisting) {
                    (allTrackIds + existingMeta.trackIds).distinct()
                } else {
                    allTrackIds.ifEmpty { existingMeta?.trackIds.orEmpty() }
                }
                val mergedStudioAlbumIds = if (shouldPreserveExisting) {
                    (studioAlbumIds + existingMeta.studioAlbumIds).distinct()
                } else {
                    studioAlbumIds.ifEmpty { existingMeta?.studioAlbumIds.orEmpty() }
                }
                val mergedAlbumIds = if (shouldPreserveExisting) {
                    (albumIds + existingMeta.albumIds).distinct()
                } else {
                    albumIds.ifEmpty { existingMeta?.albumIds.orEmpty() }
                }
                val mergedCompilationAlbumIds = if (shouldPreserveExisting) {
                    (compilationAlbumIds + existingMeta.compilationAlbumIds).distinct()
                } else {
                    compilationAlbumIds.ifEmpty { existingMeta?.compilationAlbumIds.orEmpty() }
                }
                val artistMeta = OfflineArtistMeta(
                    id = artistId,
                    name = artist.name.ifBlank { existingMeta?.name.orEmpty() },
                    cover = savedArtistCover?.takeIf { it.isNotBlank() } ?: existingMeta?.cover,
                    listeners = artist.listeners?.toString().orEmpty().ifBlank { existingMeta?.listeners.orEmpty() },
                    description = artist.description.ifBlank { existingMeta?.description.orEmpty() },
                    popularTrackIds = mergedPopularIds,
                    trackIds = mergedTrackIds,
                    studioAlbumIds = mergedStudioAlbumIds,
                    albumIds = mergedAlbumIds,
                    compilationAlbumIds = mergedCompilationAlbumIds,
                    savedAtMs = nowMs,
                    accountUid = uid,
                )

                val existingPending = pendingDownloadRequests()
                val pendingTracks = existingPending.map { it.track }
                val autoIds = existingPending.filter { it.automatic }.mapTo(HashSet()) { it.track.id }
                if (isImmediatePersistenceScope) {
                    OfflineCollectionsStore.upsertArtistWithAlbumsAndPendingTracks(
                        artistMeta = artistMeta,
                        albumMetas = albumMetas,
                        accountUid = uid,
                        tracks = pendingTracks,
                        automaticTrackIds = autoIds,
                    )
                } else {
                    withContext(NonCancellable + ioDispatcher) {
                        OfflineCollectionsStore.upsertArtistWithAlbums(
                            artistMeta = artistMeta,
                            albumMetas = albumMetas,
                            accountUid = uid,
                        )
                    }
                    if (allTracks.isEmpty()) {
                        savePendingTracksAsync(
                            tracks = pendingTracks,
                            automaticTrackIds = autoIds,
                        )
                    }
                }

                if (allTracks.isEmpty()) {
                    refreshOfflineDownloads()
                    showToast(strings.offlineSavedToast)
                } else {
                    downloadTracks(allTracks, showToast = false)
                    val anyQueuedOrDownloading = allTracks.any {
                        it.id in activeDownloadJobs || offlineDownloadQueue.any { req -> req.track.id == it.id }
                    }
                    if (anyQueuedOrDownloading) {
                        showToast(strings.artistDownloadStarted)
                    } else {
                        showToast(strings.offlineSavedToast)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                showToast(strings.offlineDownloadFailed)
            } finally {
                if (artistDownloadPrepareJobs[artistId] === selfJob) {
                    artistDownloadPrepareJobs.remove(artistId)
                }
                _state.update { it.copy(downloadingArtistIds = it.downloadingArtistIds - artistId) }
            }
        }
        if (job.isActive) {
            artistDownloadPrepareJobs[artistId] = job
        }
    }

    private fun collectArtistTrackIdsForOfflineOp(artistId: String): Set<String> {
        val st = _state.value
        val result = LinkedHashSet<String>()
        st.downloadedArtistMetas.firstOrNull { it.id == artistId }?.trackIds?.forEach {
            if (it.isNotBlank()) result.add(it)
        }
        st.downloadedArtists.firstOrNull { it.id == artistId }?.trackIds?.forEach {
            if (it.isNotBlank()) result.add(it)
        }
        st.artistPage.data?.takeIf { it.id == artistId }?.popular?.forEach {
            if (it.id.isNotBlank()) result.add(it.id)
        }
        st.cachedArtistPages[artistId]?.data?.popular?.forEach {
            if (it.id.isNotBlank()) result.add(it.id)
        }
        for (req in activeDownloadRequests.values) {
            if (req.track.artistList.any { it.id == artistId }) result.add(req.track.id)
        }
        for (req in offlineDownloadQueue) {
            if (req.track.artistList.any { it.id == artistId }) result.add(req.track.id)
        }
        for (req in retryableFailedRequests.values) {
            if (req.track.artistList.any { it.id == artistId }) result.add(req.track.id)
        }
        return result
    }

    fun cancelArtistDownload(artistId: String) {
        val id = artistId.trim()
        if (id.isBlank()) return
        val prepareJob = artistDownloadPrepareJobs.remove(id)
        val hadPrepareJob = prepareJob != null
        prepareJob?.cancel()
        _state.update { it.copy(downloadingArtistIds = it.downloadingArtistIds - id) }
        val trackIds = collectArtistTrackIdsForOfflineOp(id)
        if (trackIds.isNotEmpty()) {
            val hadActiveOrQueued = trackIds.any {
                it in activeDownloadJobs ||
                    it in retryableFailedRequests ||
                    offlineDownloadQueue.any { req -> req.track.id == it }
            }
            if (hadActiveOrQueued) {
                cancelDownloadsForTracks(trackIds)
                return
            }
        }
        if (hadPrepareJob) {
            showToast(strings.offlineDownloadStoppedToast)
        }
    }

    fun removeDownloadedArtist(artistId: String) {
        val id = artistId.trim()
        if (id.isBlank()) return
        val uid = _state.value.uid
        artistDownloadPrepareJobs.remove(id)?.cancel()
        _state.update { it.copy(downloadingArtistIds = it.downloadingArtistIds - id) }
        val inMemoryMeta = _state.value.downloadedArtistMetas.firstOrNull { it.id == id }
        val inMemoryTrackIds = LinkedHashSet<String>().apply {
            inMemoryMeta?.trackIds?.forEach { if (it.isNotBlank()) add(it) }
            addAll(collectArtistTrackIdsForOfflineOp(id))
        }

        fun cancelArtistDownloads(trackIds: Set<String>): Boolean {
            if (trackIds.isEmpty()) return false
            if (preloadedNext?.trackId in trackIds) {
                clearPreloadedNext()
            }
            var cancelledAny = false
            val beforeQueue = offlineDownloadQueue.size
            offlineDownloadQueue.removeAll { it.track.id in trackIds }
            if (offlineDownloadQueue.size != beforeQueue) cancelledAny = true
            for (tId in trackIds) {
                offlineReserve?.removePending(tId)
                if (retryableFailedRequests.remove(tId) != null) cancelledAny = true
                if (activeDownloadJobs.remove(tId)?.also { it.cancel() } != null) cancelledAny = true
                activeDownloadRequests.remove(tId)
            }
            if (cancelledAny) {
                _downloadProgress.update { it - trackIds }
                _state.update { st ->
                    st.copy(
                        downloadingTrackIds = activeDownloadJobs.keys.toSet(),
                        queuedDownloadTrackIds = offlineDownloadQueue.mapTo(HashSet()) { it.track.id },
                        downloadProgressByTrackId = st.downloadProgressByTrackId - trackIds,
                    )
                }
                if (activeDownloadJobs.isEmpty() && offlineDownloadQueue.isEmpty() && retryableFailedRequests.isEmpty()) {
                    offlineBatchTotal = 0
                    offlineBatchSaved = 0
                    offlineBatchFailed = 0
                    lastCompletedDownloadTitle = ""
                    lastCompletedDownloadArtist = ""
                    offlineBatchHasManualDownloads = false
                    notifyOfflineDownloadBridge(isActive = false, force = true)
                }
                persistPendingDownloadQueue()
            }
            return cancelledAny
        }

        fun finishArtistRemoval(hasSavedMeta: Boolean, removedAnyTrack: Boolean, cancelledAny: Boolean) {
            refreshOfflineDownloads()
            if (hasSavedMeta || removedAnyTrack || cancelledAny) {
                showToast(strings.offlineRemovedToast)
            }
            if (cancelledAny) {
                pumpOfflineDownloads()
            }
        }

        if (isImmediatePersistenceScope) {
            val savedMeta = inMemoryMeta ?: OfflineCollectionsStore.load(uid).artists.firstOrNull { it.id == id }
            val trackIds = LinkedHashSet<String>(inMemoryTrackIds).apply {
                savedMeta?.trackIds?.forEach { if (it.isNotBlank()) add(it) }
            }
            val cancelledAny = cancelArtistDownloads(trackIds)
            OfflineCollectionsStore.removeArtist(id, uid)
            var removedAnyTrack = false
            for (tId in trackIds) {
                if (OfflineMusicStore.removeTrack(tId, uid)) {
                    removedAnyTrack = true
                }
            }
            finishArtistRemoval(savedMeta != null, removedAnyTrack, cancelledAny)
            return
        }

        val initialCancelledAny = cancelArtistDownloads(inMemoryTrackIds)
        scope.launch {
            val diskMeta = if (inMemoryMeta == null) {
                withContext(ioDispatcher) {
                    OfflineCollectionsStore.load(uid).artists.firstOrNull { it.id == id }
                }
            } else {
                null
            }
            val savedMeta = inMemoryMeta ?: diskMeta
            val extraTrackIds = LinkedHashSet<String>().apply {
                diskMeta?.trackIds?.forEach { if (it.isNotBlank() && it !in inMemoryTrackIds) add(it) }
            }
            val cancelledExtra = if (!released && _state.value.uid == uid) {
                cancelArtistDownloads(extraTrackIds)
            } else {
                false
            }
            val allTrackIds = if (extraTrackIds.isEmpty()) inMemoryTrackIds else LinkedHashSet<String>(inMemoryTrackIds).apply { addAll(extraTrackIds) }
            val removedAnyTrack = withContext(ioDispatcher) {
                OfflineCollectionsStore.removeArtist(id, uid)
                var removed = false
                for (tId in allTrackIds) {
                    if (OfflineMusicStore.removeTrack(tId, uid)) {
                        removed = true
                    }
                }
                removed
            }
            if (!released && _state.value.uid == uid) {
                finishArtistRemoval(savedMeta != null, removedAnyTrack, initialCancelledAny || cancelledExtra)
            }
        }
    }

    private fun pumpOfflineDownloads() {
        if (isPumpingDownloads) return
        isPumpingDownloads = true
        val toStart = mutableListOf<Job>()
        val ownersToAdd = mutableListOf<Pair<String, OfflineTrackOwner>>()
        val uid = _state.value.uid
        try {
            while (activeDownloadJobs.size < maxConcurrentDownloads() && offlineDownloadQueue.isNotEmpty()) {
                if (_state.value.offlineMode || !_state.value.networkAvailable) break
                val request = offlineDownloadQueue.removeFirst()
                val track = request.track
                if (request.automatic && !isAutoDownloadEnabled(_state.value)) continue
                if (track.id.isBlank() || track.id in activeDownloadJobs) continue
                if (track.id in _state.value.downloadedTrackIds || OfflineMusicStore.isDownloaded(track.id, uid)) {
                    val ownerToAdd = if (!request.automatic) OfflineTrackOwner.Manual else request.owner
                    ownersToAdd += track.id to ownerToAdd
                    continue
                }
                val job = createDownloadJob(request)
                activeDownloadJobs[track.id] = job
                activeDownloadRequests[track.id] = request
                toStart += job
            }
            syncDownloadQueueState()
        } finally {
            isPumpingDownloads = false
        }
        if (ownersToAdd.isNotEmpty()) {
            if (isImmediatePersistenceScope) {
                ownersToAdd.forEach { (id, owner) -> OfflineMusicStore.addOwner(id, owner, uid) }
                refreshOfflineDownloads()
            } else {
                scope.launch {
                    withContext(ioDispatcher) {
                        ownersToAdd.forEach { (id, owner) -> OfflineMusicStore.addOwner(id, owner, uid) }
                    }
                    if (!released && _state.value.uid == uid) {
                        scheduleDebouncedOfflineRefresh()
                    }
                }
            }
        }
        toStart.forEach { it.start() }
        if (activeDownloadJobs.isEmpty() && offlineDownloadQueue.isEmpty()) {
            finishOfflineBatchIfIdle()
        } else if (activeDownloadJobs.isEmpty() && (_state.value.offlineMode || !_state.value.networkAvailable)) {
            notifyOfflineDownloadBridge(isActive = false, force = true)
        } else {
            notifyOfflineDownloadBridge(isActive = true, force = true)
            if (activeDownloadJobs.size < maxConcurrentDownloads() &&
                offlineDownloadQueue.isNotEmpty() &&
                !_state.value.offlineMode &&
                _state.value.networkAvailable
            ) {
                pumpOfflineDownloads()
            }
        }
    }

    private fun cancelSiblingActiveDownloadsForRateLimit(exceptTrackId: String) {
        val siblingIds = activeDownloadJobs.keys.filter { it != exceptTrackId }
        if (siblingIds.isEmpty()) return
        val jobsToCancel = mutableListOf<Job>()
        for (id in siblingIds) {
            activeDownloadJobs.remove(id)?.let { jobsToCancel += it }
            val req = activeDownloadRequests.remove(id)
            if (req != null) {
                retryableFailedRequests[id] = req
            }
        }
        jobsToCancel.forEach { it.cancel() }
        _downloadProgress.update { it - siblingIds.toSet() }
    }

    private fun createDownloadJob(request: OfflineDownloadRequest): Job = scope.launch(start = CoroutineStart.LAZY) {
        val track = request.track
        var wasCancelled = false
        var stopPumping = false
        val selfJob = coroutineContext[Job]
        try {
            val res = downloadSingleTrackInternal(request)
            if (res.isSuccess) {
                retryableFailedRequests.remove(track.id)
                offlineBatchSaved++
                lastCompletedDownloadTitle = track.title
                lastCompletedDownloadArtist = track.artists.ifBlank { track.artistList.joinToString(", ") { it.name } }
                _state.update { st ->
                    if (track.id in st.downloadedTrackIds) {
                        st
                    } else {
                        st.copy(downloadedTrackIds = st.downloadedTrackIds + track.id)
                    }
                }
                val moreDownloadsPending = offlineDownloadQueue.isNotEmpty() || activeDownloadJobs.size > 1
                if (moreDownloadsPending && !isImmediatePersistenceScope) {
                    scheduleDebouncedOfflineRefresh()
                } else {
                    refreshOfflineDownloads()
                }
                maybeSwitchCurrentTrackToOfflineFile(track.id)
            } else {
                val err = res.exceptionOrNull()
                if (err is CancellationException) {
                    wasCancelled = true
                    throw err
                }
                if (err is ApiProtectionException) {
                    when (err) {
                        is ApiProtectionException.RateLimited,
                        is ApiProtectionException.CaptchaRequired,
                        is ApiProtectionException.AccessRestricted,
                        is ApiProtectionException.CooldownActive,
                        -> {
                            retryableFailedRequests[track.id] = request
                            stopPumping = true
                            if (err is ApiProtectionException.RateLimited || err is ApiProtectionException.CaptchaRequired) {
                                cancelSiblingActiveDownloadsForRateLimit(exceptTrackId = track.id)
                            }
                            if (!request.automatic) {
                                showToast(localizedProtectionMessage(err))
                            }
                        }
                        is ApiProtectionException.AdSubstituted -> {
                            offlineBatchFailed++
                            if (!request.automatic) {
                                showToast(strings.adSubstitutedError)
                            }
                        }
                        else -> {
                            offlineBatchFailed++
                            if (!request.automatic && offlineBatchTotal == 1) {
                                showToast(localizedProtectionMessage(err))
                            }
                        }
                    }
                } else if (_state.value.offlineMode || !_state.value.networkAvailable) {
                    retryableFailedRequests[track.id] = request
                } else {
                    offlineBatchFailed++
                    if (!request.automatic && offlineBatchTotal == 1) {
                        showToast(err?.message ?: strings.offlineDownloadFailed)
                    }
                }
            }
        } catch (e: CancellationException) {
            wasCancelled = true
            throw e
        } finally {
            if (activeDownloadJobs[track.id] === selfJob) {
                activeDownloadJobs.remove(track.id)
                activeDownloadRequests.remove(track.id)
            }
            val activeIdsSnapshot = activeDownloadJobs.keys.toSet()
            if (track.id !in activeIdsSnapshot) {
                _downloadProgress.update { it - track.id }
            }
            _state.update { st ->
                val activeIds = activeDownloadJobs.keys.toSet()
                val queuedIds = offlineDownloadQueue.mapTo(HashSet()) { it.track.id }
                val updatedProgress = if (track.id in activeIds) {
                    st.downloadProgressByTrackId
                } else {
                    st.downloadProgressByTrackId - track.id
                }
                st.copy(
                    downloadingTrackIds = activeIds,
                    queuedDownloadTrackIds = queuedIds,
                    downloadProgressByTrackId = updatedProgress,
                )
            }
            if (stopPumping && retryableFailedRequests.isNotEmpty() && !released) {
                persistPendingDownloadQueue()
            }
            if (!wasCancelled && !stopPumping && !released) {
                pumpOfflineDownloads()
            }
        }
    }

    private fun finishOfflineBatchIfIdle() {
        if (activeDownloadJobs.isNotEmpty() || offlineDownloadQueue.isNotEmpty()) return
        if (_state.value.offlineMode || !_state.value.networkAvailable) {
            if (retryableFailedRequests.isNotEmpty()) {
                persistPendingDownloadQueue()
            }
            notifyOfflineDownloadBridge(isActive = false, force = true)
            return
        }
        retryableFailedRequests.clear()
        savePendingTracksAsync(emptyList())
        val saved = offlineBatchSaved
        val total = offlineBatchTotal
        val failed = offlineBatchFailed
        val notify = offlineBatchHasManualDownloads
        if (saved > 0 || offlineRefreshCoalesceJob?.isActive == true) {
            refreshOfflineDownloads()
        }
        if (!notify) {
            offlineBatchSaved = 0
            offlineBatchTotal = 0
            offlineBatchFailed = 0
            lastCompletedDownloadTitle = ""
            lastCompletedDownloadArtist = ""
        }
        notifyOfflineDownloadBridge(isActive = false, force = true)
        offlineBatchHasManualDownloads = false
        offlineBatchSaved = 0
        offlineBatchTotal = 0
        offlineBatchFailed = 0
        lastCompletedDownloadTitle = ""
        lastCompletedDownloadArtist = ""
        if (!notify) return
        if (saved > 0) {
            showToast(if (total <= 1) strings.offlineSavedToast else strings.offlineBatchDone(saved))
        } else if (failed > 0 && total > 1) {
            showToast(strings.offlineDownloadFailed)
        }
    }

    fun cancelDownloadsForTracks(trackIds: Collection<String>) {
        val idSet = trackIds.filterTo(HashSet()) { it.isNotBlank() }
        if (idSet.isEmpty()) return
        val beforeQueueSize = offlineDownloadQueue.size
        offlineDownloadQueue.removeAll { it.track.id in idSet }
        var cancelledCount = beforeQueueSize - offlineDownloadQueue.size
        for (id in idSet) {
            if (retryableFailedRequests.remove(id) != null) {
                cancelledCount++
            }
            val job = activeDownloadJobs.remove(id)
            activeDownloadRequests.remove(id)
            if (job != null) {
                job.cancel()
                cancelledCount++
            }
        }
        if (cancelledCount <= 0) return
        _downloadProgress.update { it - idSet }
        _state.update { st ->
            st.copy(
                downloadingTrackIds = activeDownloadJobs.keys.toSet(),
                queuedDownloadTrackIds = offlineDownloadQueue.mapTo(HashSet()) { it.track.id },
                downloadProgressByTrackId = st.downloadProgressByTrackId - idSet,
            )
        }
        if (activeDownloadJobs.isEmpty() && offlineDownloadQueue.isEmpty() && retryableFailedRequests.isEmpty()) {
            offlineBatchTotal = 0
            offlineBatchSaved = 0
            offlineBatchFailed = 0
            lastCompletedDownloadTitle = ""
            lastCompletedDownloadArtist = ""
            savePendingTracksAsync(emptyList())
            offlineBatchHasManualDownloads = false
            notifyOfflineDownloadBridge(isActive = false, force = true)
        } else {
            offlineBatchTotal =
                (offlineBatchTotal - cancelledCount).coerceAtLeast(offlineBatchSaved + offlineBatchFailed)
            offlineBatchHasManualDownloads =
                activeDownloadRequests.values.any { !it.automatic } ||
                    offlineDownloadQueue.any { !it.automatic } ||
                    retryableFailedRequests.values.any { !it.automatic } ||
                    (offlineBatchSaved > 0 && offlineBatchHasManualDownloads)
            if (!offlineBatchHasManualDownloads && lastBridgeActive) {
                notifyOfflineDownloadBridge(isActive = false, force = true)
            }
            persistPendingDownloadQueue()
        }
        showToast(strings.offlineDownloadStoppedToast)
        pumpOfflineDownloads()
    }

    fun removeDownloadedTrack(trackId: String) {
        if (trackId.isBlank()) return
        val uid = _state.value.uid
        if (preloadedNext?.trackId == trackId || preloadNextJob?.isActive == true) {
            clearPreloadedNext()
        }
        offlineReserve?.removePending(trackId)
        val removedFromQueue = offlineDownloadQueue.removeAll { it.track.id == trackId }
        val removedFromRetryable = retryableFailedRequests.remove(trackId) != null
        val cancelledJob = activeDownloadJobs.remove(trackId)?.also { it.cancel() } != null
        activeDownloadRequests.remove(trackId)
        val needPump = removedFromQueue || cancelledJob || removedFromRetryable
        if (needPump) {
            _downloadProgress.update { it - trackId }
            _state.update { st ->
                st.copy(
                    downloadingTrackIds = activeDownloadJobs.keys.toSet(),
                    queuedDownloadTrackIds = offlineDownloadQueue.mapTo(HashSet()) { it.track.id },
                    downloadProgressByTrackId = st.downloadProgressByTrackId - trackId,
                )
            }
            if (activeDownloadJobs.isEmpty() && offlineDownloadQueue.isEmpty() && retryableFailedRequests.isEmpty()) {
                offlineBatchTotal = 0
                offlineBatchSaved = 0
                offlineBatchFailed = 0
                lastCompletedDownloadTitle = ""
                lastCompletedDownloadArtist = ""
                offlineBatchHasManualDownloads = false
                notifyOfflineDownloadBridge(isActive = false, force = true)
            }
        }
        if (isImmediatePersistenceScope) {
            val removed = OfflineMusicStore.removeTrack(trackId, uid)
            refreshOfflineDownloads()
            if (removed) {
                showToast(strings.offlineRemovedToast)
            }
            if (needPump) {
                pumpOfflineDownloads()
            }
            return
        }
        scope.launch {
            val removed = withContext(ioDispatcher) {
                OfflineMusicStore.removeTrack(trackId, uid)
            }
            if (released) return@launch
            if (_state.value.uid == uid) {
                refreshOfflineDownloads()
                if (removed) {
                    showToast(strings.offlineRemovedToast)
                }
            }
            if (needPump) {
                pumpOfflineDownloads()
            }
        }
    }

    fun clearOfflineDownloads() {
        val uid = _state.value.uid
        clearPreloadedNext()
        offlineReserve?.clearPending()
        val jobsToCancel = activeDownloadJobs.values.toList()
        activeDownloadJobs.clear()
        activeDownloadRequests.clear()
        jobsToCancel.forEach { it.cancel() }
        offlineDownloadQueue.clear()
        retryableFailedRequests.clear()
        offlineBatchSaved = 0
        offlineBatchTotal = 0
        offlineBatchFailed = 0
        offlineBatchHasManualDownloads = false
        lastCompletedDownloadTitle = ""
        lastCompletedDownloadArtist = ""
        _downloadProgress.value = emptyMap()
        _state.update {
            it.copy(
                downloadingTrackIds = emptySet(),
                queuedDownloadTrackIds = emptySet(),
                downloadProgressByTrackId = emptyMap(),
            )
        }
        notifyOfflineDownloadBridge(isActive = false, force = true)
        pendingPersistGeneration++
        pendingQueuePersistJob?.cancel()
        pendingQueuePersistJob = null
        if (isImmediatePersistenceScope) {
            val cleared = OfflineMusicStore.clearAccount(uid)
            OfflineCollectionsStore.clear(uid)
            savePendingTracksAsync(emptyList())
            refreshOfflineDownloads()
            if (_state.value.storageBreakdown.scanned) {
                refreshStorageBreakdown()
            }
            if (cleared) {
                showToast(strings.offlineClearedToast)
            }
            return
        }
        scope.launch {
            val cleared = withContext(ioDispatcher) {
                val didClear = OfflineMusicStore.clearAccount(uid)
                OfflineCollectionsStore.clear(uid)
                didClear
            }
            if (released || _state.value.uid != uid) return@launch
            savePendingTracksAsync(emptyList())
            refreshOfflineDownloads()
            if (_state.value.storageBreakdown.scanned) {
                refreshStorageBreakdown()
            }
            if (cleared) {
                showToast(strings.offlineClearedToast)
            }
        }
    }

    private fun maybeSwitchCurrentTrackToOfflineFile(downloadedTrackId: String) {
        val st = _state.value
        val p = st.player
        val cur = p.currentTrack ?: return
        if (cur.id != downloadedTrackId || p.trailerMode || activePlaybackFile != null || p.formatLabel == "OFFLINE") return
        if (com.yawave.app.network.FckCensorService.localReplacementPath(cur.id, allowWhenDisabled = st.uncensoredTracks) != null) return
        if (!shouldUseOfflineTrack(cur.id, st, cur.durationMs)) return
        if (!OfflineMusicStore.isDownloaded(cur.id, st.uid)) return
        val audio = audioPlayer?.state?.value
        if (currentEpochMillis() < crossfadeActiveUntilMs) return
        if (audio?.status == PlaybackStatus.Ended) return
        val isPaused = !p.isPlaying
        val isLoadingOrError = audio != null && (
            audio.status == PlaybackStatus.Loading ||
                audio.status == PlaybackStatus.Error
        )
        val nowMs = currentEpochMillis()
        val isSustainedBuffering = audio != null &&
            audio.status == PlaybackStatus.Playing &&
            audio.buffering &&
            bufferingStartedAtMs > 0L &&
            (nowMs - bufferingStartedAtMs) >= 2_500L
        if (!isPaused && !isLoadingOrError && !isSustainedBuffering) return
        val livePos = audio?.positionSec?.takeIf { it.isFinite() && it >= 0f } ?: _playbackPositionSec.value
        val startPos = if (livePos > 0.15f) livePos else 0f
        startTrackPlayback(
            track = cur,
            startPositionSec = startPos,
            preservePlayState = true,
            preserveFeedbackState = true,
        )
    }

    private suspend fun downloadSingleTrackInternal(request: OfflineDownloadRequest): Result<String> = withContext(ioDispatcher) {
        var stagingFile: com.yawave.app.offline.OfflineReserveStagingFile? = null
        try {
            runCatching {
                val track = request.track
                val uncensoredEnabled = _state.value.uncensoredTracks
                if (uncensoredEnabled) {
                    runCatching { com.yawave.app.network.FckCensorService.ensureLoaded(api.client, force = true) }
                        .onFailure { if (it is CancellationException) throw it }
                }
                val localReplacementPath = com.yawave.app.network.FckCensorService.localReplacementPath(
                    track.id,
                    allowWhenDisabled = uncensoredEnabled,
                )
                val localBytes = localReplacementPath
                    ?.let(com.yawave.app.network.LocalAudioReplacements::readLocalAudioBytes)
                    ?.takeIf { it.isNotEmpty() }
                val magicPrefix: ByteArray
                val totalSizeBytes: Long
                val formatLabel: String
                val extSourcePath: String?
                var inMemoryBytes: ByteArray? = localBytes
                if (localBytes != null) {
                    if (track.id in _state.value.downloadingTrackIds) {
                        _downloadProgress.update { it + (track.id to 1f) }
                    }
                    magicPrefix = localBytes
                    totalSizeBytes = localBytes.size.toLong()
                    formatLabel = "LOCAL"
                    extSourcePath = localReplacementPath
                } else {
                    val uncensoredUrls = if (uncensoredEnabled) {
                        com.yawave.app.network.FckCensorService.remoteReplacementUrls(track.id, allowWhenDisabled = true)
                    } else {
                        emptyList()
                    }
                    val (downloadUrls, resolvedLabel) = if (uncensoredUrls.isNotEmpty()) {
                        uncensoredUrls to "UNCENSORED"
                    } else {
                        val stream = api.streamUrl(track.id).getOrThrow()
                        listOf(stream.url) to stream.format
                    }
                    var lastEmittedProgress = -1f
                    var lastProgressEmitMs = 0L
                    var lastBridgeNotifyMs = 0L
                    val prefixBuf = ByteArray(64)
                    var prefixLen = 0
                    val testChunks = if (isTestScope) ArrayList<ByteArray>() else null
                    val useBackgroundDownloader = !isTestScope && com.yawave.app.network.PlatformBackgroundFileDownloader.isAvailable
                    if (!isTestScope) {
                        stagingFile = createOfflineReserveStagingFile()
                    }
                    val downloadedSize: Long
                    var completedDownloadUrl: String? = downloadUrls.firstOrNull()
                    if (useBackgroundDownloader) {
                        val staging = requireNotNull(stagingFile)
                        // Release any open FILE* handle before URLSession moves the downloaded file into place.
                        staging.close()
                        val downloadRequestClass = if (request.automatic) RequestClass.BackgroundAuto else RequestClass.ManualDownload
                        val headers = mapOf(
                            io.ktor.http.HttpHeaders.UserAgent to api.userAgent(),
                            io.ktor.http.HttpHeaders.AcceptEncoding to "identity",
                        )
                        var bgDownloadedSize = -1L
                        var lastBgError: Throwable? = null
                        for ((urlIdx, currentUrl) in downloadUrls.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            check(!api.offlineMode) { "Offline mode" }
                            val host = currentUrl.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
                            if (host == "api.music.yandex.net" || host == "api.music.yandex.ru") {
                                api.protectionGuard.acquire(downloadRequestClass)
                            }
                            val taskKey = "manual-${OfflineIndexCodec.sanitizeTrackId(track.id)}-${currentEpochMillis()}-$urlIdx"
                            val bgResult = com.yawave.app.network.PlatformBackgroundFileDownloader.downloadToFile(
                                taskKey = taskKey,
                                url = currentUrl,
                                headers = headers,
                                destinationPath = staging.path,
                                onProgress = { downloadedBytes, totalBytes ->
                                    val progress = if (totalBytes > 0L) {
                                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0.1f
                                    }
                                    val nowMs = currentEpochMillis()
                                    val delta = kotlin.math.abs(progress - lastEmittedProgress)
                                    if (lastEmittedProgress < 0f || delta >= 0.05f || (progress >= 1f && lastEmittedProgress < 1f) || nowMs - lastProgressEmitMs >= 350L) {
                                        if (progress != lastEmittedProgress) {
                                            lastEmittedProgress = progress
                                            lastProgressEmitMs = nowMs
                                            if (track.id in _state.value.downloadingTrackIds) {
                                                _downloadProgress.update { it + (track.id to progress) }
                                            }
                                            if (lastBridgeNotifyMs == 0L || nowMs - lastBridgeNotifyMs >= 400L) {
                                                lastBridgeNotifyMs = nowMs
                                                scope.launch {
                                                    if (!released && track.id in activeDownloadJobs) {
                                                        notifyOfflineDownloadBridge(isActive = true)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                            if (bgResult.success) {
                                val inspected = com.yawave.app.network.PlatformBackgroundFileDownloader.inspectFile(
                                    path = staging.path,
                                    maxPrefixBytes = prefixBuf.size,
                                )
                                if (inspected != null && inspected.sizeBytes > 0L) {
                                    bgDownloadedSize = inspected.sizeBytes
                                    prefixLen = minOf(inspected.magicPrefix.size, prefixBuf.size)
                                    inspected.magicPrefix.copyInto(prefixBuf, destinationOffset = 0, startIndex = 0, endIndex = prefixLen)
                                    completedDownloadUrl = currentUrl
                                    break
                                }
                                lastBgError = IllegalStateException("Empty downloaded file")
                            } else {
                                val code = bgResult.statusCode
                                if (code == 429 || code == 403 || code == 401) {
                                    throw api.protectionGuard.classifyAndRecordHttpFailure(
                                        code,
                                        io.ktor.http.Headers.Empty,
                                        bgResult.errorMessage.orEmpty(),
                                        null,
                                    )
                                }
                                if (currentUrl.startsWith(com.yawave.app.network.FckCensorService.KAJITSY_MIRROR_ORIGIN, ignoreCase = true) && code !in 400..499) {
                                    com.yawave.app.network.FckCensorService.reportMirrorFailure()
                                }
                                lastBgError = IllegalStateException(
                                    bgResult.errorMessage?.takeIf { it.isNotBlank() }
                                        ?: if (code != 0) "HTTP $code" else strings.offlineDownloadFailed,
                                )
                            }
                        }
                        if (bgDownloadedSize <= 0L) {
                            throw lastBgError ?: IllegalStateException(strings.offlineDownloadFailed)
                        }
                        downloadedSize = bgDownloadedSize
                    } else {
                        downloadedSize = api.fetchStreamToSinkWithFallback(
                            urls = downloadUrls,
                            requestClass = if (request.automatic) RequestClass.BackgroundAuto else RequestClass.ManualDownload,
                            onReset = {
                                if (testChunks != null) {
                                    testChunks.clear()
                                } else {
                                    withContext(NonCancellable) {
                                        val previous = stagingFile
                                        val next = createOfflineReserveStagingFile()
                                        stagingFile = next
                                        if (previous != null) {
                                            runCatching { previous.close() }
                                            runCatching { previous.delete() }
                                        }
                                    }
                                }
                                prefixLen = 0
                            },
                            onWrite = { chunk, length ->
                                if (prefixLen < prefixBuf.size) {
                                    val toCopy = minOf(length, prefixBuf.size - prefixLen)
                                    chunk.copyInto(prefixBuf, destinationOffset = prefixLen, startIndex = 0, endIndex = toCopy)
                                    prefixLen += toCopy
                                }
                                if (testChunks != null) {
                                    testChunks.add(chunk.copyOf(length))
                                } else {
                                    requireNotNull(stagingFile).append(chunk, length)
                                }
                            },
                            onChunkRead = { chunkBytes, totalRead, contentLength ->
                                currentCoroutineContext().ensureActive()
                                downloadSpeedLimiter.throttle(chunkBytes) { _state.value.downloadSpeedLimitKbps }
                                currentCoroutineContext().ensureActive()
                                val progress = if (contentLength > 0L) {
                                    (totalRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.1f
                                }
                                val nowMs = currentEpochMillis()
                                val delta = kotlin.math.abs(progress - lastEmittedProgress)
                                if (lastEmittedProgress < 0f || delta >= 0.05f || (progress >= 1f && lastEmittedProgress < 1f) || nowMs - lastProgressEmitMs >= 350L) {
                                    if (progress != lastEmittedProgress) {
                                        lastEmittedProgress = progress
                                        lastProgressEmitMs = nowMs
                                        if (track.id in _state.value.downloadingTrackIds) {
                                            _downloadProgress.update { it + (track.id to progress) }
                                        }
                                        if (lastBridgeNotifyMs == 0L || nowMs - lastBridgeNotifyMs >= 400L) {
                                            lastBridgeNotifyMs = nowMs
                                            scope.launch {
                                                if (!released && track.id in activeDownloadJobs) {
                                                    notifyOfflineDownloadBridge(isActive = true)
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        ).getOrThrow()
                    }
                    if (downloadedSize <= 0L) error(strings.offlineDownloadFailed)
                    if (!isPlausibleOfflineAudioSize(downloadedSize, track.durationMs)) {
                        error(strings.offlineDownloadFailed)
                    }
                    if (testChunks != null) {
                        val combined = ByteArray(downloadedSize.toInt())
                        var pos = 0
                        for (c in testChunks) {
                            c.copyInto(combined, destinationOffset = pos)
                            pos += c.size
                        }
                        inMemoryBytes = combined
                    } else if (!useBackgroundDownloader) {
                        requireNotNull(stagingFile).close()
                    }
                    magicPrefix = if (prefixLen == prefixBuf.size) prefixBuf else prefixBuf.copyOf(prefixLen)
                    totalSizeBytes = downloadedSize
                    formatLabel = resolvedLabel
                    extSourcePath = completedDownloadUrl ?: downloadUrls.firstOrNull()
                }
                val detected = com.yawave.app.audio.detectAudioFormatFromMagic(magicPrefix)
                val urlPathExt = extSourcePath
                    ?.substringBefore('?')
                    ?.substringBefore('#')
                    ?.replace('\\', '/')
                    ?.substringAfterLast('/')
                    ?.substringAfterLast('.', missingDelimiterValue = "")
                    ?.lowercase()
                    ?.takeIf { it in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus") }
                val ext = detected?.extension ?: urlPathExt ?: when {
                    formatLabel.contains("flac", ignoreCase = true) -> "flac"
                    formatLabel.contains("aac", ignoreCase = true) || formatLabel.contains(
                        "m4a",
                        ignoreCase = true
                    ) -> "m4a"

                    else -> "mp3"
                }
                val fileName = "${OfflineIndexCodec.sanitizeTrackId(track.id)}.$ext"
                val downloadRequestClass = if (request.automatic) RequestClass.BackgroundAuto else RequestClass.ManualDownload
                val (lyrics, coverBytes, artistBytes) = coroutineScope {
                    val lyricsDeferred = async {
                        val player = _state.value.player
                        val loaded = player.lyrics?.takeIf { lyrics ->
                            lyrics.synced.any { it.text.isNotBlank() } || lyrics.text.any { it.isNotBlank() }
                        }
                        if (player.currentTrack?.id == track.id && loaded != null) loaded else loadLyricsForTrack(track, requestClass = downloadRequestClass)
                    }
                    val coverUrl = if (OfflineMusicStore.localTrackCoverUri(track.id) != null) {
                        null
                    } else {
                        track.cover?.takeIf { it.isNotBlank() }?.let { pic(it, 400) }
                    }
                    val coverDeferred = async { coverUrl?.let { fetchCoverBytesCached(it) } }
                    val artistArtwork = track.artistList
                        .asSequence()
                        .filter { it.id.isNotBlank() }
                        .take(4)
                        .map { artist ->
                            async {
                                val bytes: ByteArray? = if (OfflineMusicStore.localArtistCoverUri(artist.id) != null) {
                                    null
                                } else {
                                    val coverUri = artist.cover?.takeIf { it.isNotBlank() }
                                        ?: cachedArtistBrief(artist.id)?.cover?.takeIf { it.isNotBlank() }
                                        ?: fetchArtistBrief(artist.id, requestClass = downloadRequestClass)?.cover?.takeIf { it.isNotBlank() }
                                    coverUri?.let { fetchCoverBytesCached(pic(it, 200)) }
                                }
                                artist.id to bytes
                            }
                        }
                        .toList()
                    Triple(lyricsDeferred.await(), coverDeferred.await(), artistArtwork.map { it.await() })
                }
                val meta = OfflineTrackMeta.fromTrack(
                    track = track,
                    fileName = fileName,
                    formatLabel = formatLabel.ifBlank { "OFFLINE" },
                    sizeBytes = totalSizeBytes,
                    savedAtMs = currentEpochMillis(),
                    isAutoDownloaded = request.automatic,
                    lyrics = lyrics,
                ).withOwners(setOf(request.owner)).copy(accountUid = _state.value.uid)
                currentCoroutineContext().ensureActive()
                val localPath = if (inMemoryBytes != null) {
                    OfflineMusicStore.saveTrack(meta, inMemoryBytes).getOrThrow()
                } else {
                    OfflineMusicStore.importTrack(meta, requireNotNull(stagingFile).path, moveSource = true).getOrThrow()
                }
                coverBytes?.let { OfflineMusicStore.saveArtwork(OfflineArtwork.trackKey(track.id), it) }
                artistBytes.forEach { (artistId, artwork) ->
                    artwork?.let { OfflineMusicStore.saveArtwork(OfflineArtwork.artistKey(artistId), it) }
                }
                localPath
            }.onFailure {
                if (it is CancellationException) throw it
            }
        } finally {
            stagingFile?.let { file ->
                withContext(NonCancellable) {
                    runCatching { file.close() }
                    runCatching { file.delete() }
                }
            }
        }
    }

    // ---------- Cloud Sync Internal Bridge Helpers ----------

    internal fun updatePlaybackPositionFromCloudSync(
        positionSec: Float,
        playbackRate: Float,
        isPlaying: Boolean,
    ) {
        val safePos = positionSec.coerceAtLeast(0f)
        _playbackPositionSec.value = safePos
        updateMediaTimeline(positionSec = safePos, playbackRate = playbackRate, isBuffering = false)
        _state.update { st ->
            if (st.player.positionSec == safePos && st.player.isPlaying == isPlaying) {
                st
            } else {
                st.copy(player = st.player.copy(positionSec = safePos, isPlaying = isPlaying))
            }
        }
    }

    internal fun projectRemoteCloudState(
        queue: List<Track>,
        index: Int,
        isPlaying: Boolean,
        positionSec: Float,
        playbackSpeed: Float,
        repeatMode: RepeatMode,
        shuffle: Boolean,
        isWaveQueue: Boolean,
        sourceTitle: String,
        sourceHeader: String,
        sourceTarget: String,
        waveSessionId: String,
        waveStation: String,
    ) {
        if (queue.isEmpty()) return
        val safeIndex = index.coerceIn(0, queue.lastIndex)
        val nextTrack = queue[safeIndex]
        val safePos = positionSec.coerceAtLeast(0f)
        val safeSpeed = playbackSpeed.coerceIn(0.5f, 2.0f)
        _playbackPositionSec.value = safePos
        updateMediaTimeline(positionSec = safePos, playbackRate = safeSpeed, isBuffering = false, bumpEpoch = true)
        var shouldLoadMetadata = false
        _state.update { st ->
            val prevTrack = st.player.currentTrack
            val trackChanged = prevTrack?.id != nextTrack.id
            val metadataHydrated = !trackChanged &&
                (prevTrack.title != nextTrack.title || prevTrack.artists != nextTrack.artists) &&
                st.player.lyrics == null
            shouldLoadMetadata = trackChanged || metadataHydrated
            st.copy(
                wave = if (isWaveQueue) {
                    st.wave.copy(
                        sessionId = waveSessionId.ifBlank { st.wave.sessionId },
                        activeStation = waveStation.ifBlank { st.wave.activeStation },
                    )
                } else {
                    st.wave
                },
                player = st.player.copy(
                    queue = queue,
                    index = safeIndex,
                    isPlaying = isPlaying,
                    positionSec = safePos,
                    playbackSpeed = safeSpeed,
                    repeatMode = repeatMode,
                    shuffle = shuffle,
                    isWaveQueue = isWaveQueue,
                    trailerMode = false,
                    sourceTitle = sourceTitle.ifBlank { st.player.sourceTitle },
                    sourceHeader = sourceHeader.ifBlank { st.player.sourceHeader },
                    sourceTarget = sourceTarget.ifBlank { st.player.sourceTarget },
                    lyrics = if (trackChanged) null else st.player.lyrics,
                    lyricsLoading = if (trackChanged) false else st.player.lyricsLoading,
                    similarTracks = if (trackChanged) emptyList() else st.player.similarTracks,
                ),
            )
        }
        if (shouldLoadMetadata) {
            loadTrackMetadata(nextTrack)
        }
    }

    internal fun canRestoreInitialStateFromCloud(remoteTimestampMs: Long): Boolean {
        val st = _state.value
        if (st.offlineMode || st.wave.playbackMode == WavePlaybackMode.Offline) return false
        if (playbackGeneration != 0L || st.player.isPlaying) return false
        val hasLocalTrack = st.player.currentTrack != null
        return !hasLocalTrack || (remoteTimestampMs > 0L && remoteTimestampMs > lastPlayedAtMs)
    }

    internal fun applyCloudRestoredQueue(
        tracks: List<Track>,
        adopted: AdoptedRemoteQueue,
        nextRecommended: Track?,
        positionMs: Long,
        speed: Double,
        remoteTimestampMs: Long,
    ) {
        if (tracks.isEmpty()) return
        val safeIndex = adopted.currentIndex.coerceIn(0, tracks.lastIndex)
        val current = tracks[safeIndex]
        val durSec = current.durationMs / 1000f
        val posSec = if (durSec > 0f) (positionMs / 1000f).coerceIn(0f, durSec) else (positionMs / 1000f).coerceAtLeast(0f)
        val safeSpeed = speed.toFloat().coerceIn(0.5f, 2.0f)
        if (remoteTimestampMs > 0L) {
            lastPlayedAtMs = remoteTimestampMs
        }
        val waveStation = adopted.waveSeeds.joinToString(",").ifBlank { WAVE }
        if (adopted.isWaveQueue) {
            waveController.adoptRemoteWaveSession(
                sessionId = adopted.waveSessionId,
                station = waveStation,
                tracks = tracks,
                currentIndex = safeIndex,
                recommendedNext = nextRecommended,
            )
        }
        shuffleOrder = if (adopted.shuffleEnabled && adopted.shuffleOrder.size == tracks.size) {
            adopted.shuffleOrder
        } else {
            emptyList()
        }
        _playbackPositionSec.value = posSec
        updateMediaTimeline(positionSec = posSec, playbackRate = safeSpeed, isBuffering = false, bumpEpoch = true)
        _state.update { st ->
            st.copy(
                player = st.player.copy(
                    queue = tracks,
                    index = safeIndex,
                    isPlaying = false,
                    positionSec = posSec,
                    playbackSpeed = safeSpeed,
                    repeatMode = adopted.repeatMode,
                    shuffle = if (adopted.isWaveQueue) false else adopted.shuffleEnabled,
                    isWaveQueue = adopted.isWaveQueue,
                    trailerMode = false,
                    sourceTarget = adopted.sourceTarget,
                    formatLabel = "",
                    lyrics = null,
                ),
            )
        }
        queueSourceGeneration++
        expandedQueueGeneration = if (adopted.isWaveQueue) queueSourceGeneration else -1L
        loadTrackMetadata(current)
        if (!adopted.isWaveQueue) {
            scheduleRestoredQueueExpansionIfNeeded()
        }
        persistSettingsDebounced()
    }

    internal fun applyCloudHandover(
        tracks: List<Track>,
        adopted: AdoptedRemoteQueue,
        nextRecommended: Track?,
        positionMs: Long,
        paused: Boolean,
        speed: Double,
    ) {
        if (tracks.isEmpty()) return
        val safeIndex = adopted.currentIndex.coerceIn(0, tracks.lastIndex)
        val current = tracks[safeIndex]
        val posSec = (positionMs / 1000f).coerceAtLeast(0f)
        val safeSpeed = speed.toFloat().coerceIn(0.5f, 2.0f)
        queueSourceGeneration++
        expandedQueueGeneration = if (adopted.isWaveQueue) queueSourceGeneration else -1L
        queueExpandJob?.cancel()
        queueExpandJob = null
        isProjectingGuestQueue = false
        val waveStation = adopted.waveSeeds.joinToString(",").ifBlank { WAVE }
        if (adopted.isWaveQueue) {
            waveController.adoptRemoteWaveSession(
                sessionId = adopted.waveSessionId,
                station = waveStation,
                tracks = tracks,
                currentIndex = safeIndex,
                recommendedNext = nextRecommended,
            )
        } else {
            wavePlayJob?.cancel()
            waveMoreJob?.cancel()
            waveGeneration++
            activeWaveSessionId = ""
            activeWaveStation = ""
            pendingWaveAdvance = false
            pendingWaveFeedbacks.clear()
            waveController.clearSavedOnlineWave()
        }
        shuffleOrder = if (adopted.shuffleEnabled && !adopted.isWaveQueue) {
            adopted.shuffleOrder.takeIf { it.size == tracks.size } ?: buildShuffleOrder(tracks.size, safeIndex)
        } else {
            emptyList()
        }
        val prevPlayer = _state.value.player
        val alreadyPlayingSameTrack = !paused &&
            prevPlayer.isPlaying &&
            prevPlayer.currentTrack?.id == current.id &&
            (activeAudioGen == playbackGeneration || streamLoadJob?.isActive == true) &&
            (isCrossfadeActive() || kotlin.math.abs(_playbackPositionSec.value - posSec) <= 4.0f)
        if (alreadyPlayingSameTrack) {
            audioPlayer?.setPlaybackRate(safeSpeed)
            _state.update { st ->
                st.copy(
                    player = st.player.copy(
                        queue = tracks,
                        index = safeIndex,
                        isPlaying = true,
                        playbackSpeed = safeSpeed,
                        repeatMode = adopted.repeatMode,
                        shuffle = if (adopted.isWaveQueue) false else adopted.shuffleEnabled,
                        isWaveQueue = adopted.isWaveQueue,
                        trailerMode = false,
                        sourceTarget = adopted.sourceTarget,
                    ),
                )
            }
            observeUpcomingQueueForSlopless(tracks, safeIndex)
            syncHostQueueToRoom()
            lastPlayedAtMs = currentEpochMillis()
            persistSettingsDebounced()
            return
        }
        _playbackPositionSec.value = posSec
        audioPlayer?.setPlaybackRate(safeSpeed)
        updateMediaTimeline(positionSec = posSec, playbackRate = safeSpeed, isBuffering = !paused, bumpEpoch = true)
        _state.update { st ->
            st.copy(
                player = st.player.copy(
                    queue = tracks,
                    index = safeIndex,
                    isPlaying = !paused,
                    positionSec = posSec,
                    playbackSpeed = safeSpeed,
                    repeatMode = adopted.repeatMode,
                    shuffle = if (adopted.isWaveQueue) false else adopted.shuffleEnabled,
                    isWaveQueue = adopted.isWaveQueue,
                    trailerMode = false,
                    sourceTarget = adopted.sourceTarget,
                    formatLabel = "",
                    lyrics = null,
                    lyricsLoading = true,
                    similarTracks = emptyList(),
                ),
            )
        }
        if (!paused) {
            startTrackPlayback(current, startPositionSec = posSec)
            cloudSyncController.onLocalTrackStarted(
                track = current,
                positionMs = positionMs,
                isPlaying = true,
                speed = safeSpeed.toDouble(),
            )
        } else {
            playbackPauseGeneration++
            playbackWatchdog?.cancel()
            audioPlayer?.pause()
            tickerJob?.cancel()
        }
        observeUpcomingQueueForSlopless(tracks, safeIndex)
        syncHostQueueToRoom()
        loadTrackMetadata(current)
        if (!adopted.isWaveQueue) {
            scheduleRestoredQueueExpansionIfNeeded()
        }
        lastPlayedAtMs = currentEpochMillis()
        persistSettingsDebounced()
    }

    internal fun playFromCloudSync() {
        val p = _state.value.player
        val current = p.currentTrack ?: return
        if (p.isPlaying) return
        val currentPos = _playbackPositionSec.value
        if (audioPlayer != null) {
            val audioStatus = audioPlayer.state.value.status
            if (activeAudioGen != playbackGeneration ||
                audioStatus == PlaybackStatus.Idle ||
                audioStatus == PlaybackStatus.Error
            ) {
                _state.update { it.copy(player = it.player.copy(isPlaying = true, positionSec = currentPos)) }
                startTrackPlayback(current, startPositionSec = currentPos)
            } else {
                updateMediaTimeline(positionSec = currentPos, isBuffering = false, bumpEpoch = true)
                _state.update { it.copy(player = it.player.copy(isPlaying = true, positionSec = currentPos)) }
                audioPlayer.play()
                armPlaybackWatchdog()
            }
        } else {
            _state.update { it.copy(player = it.player.copy(isPlaying = true, positionSec = currentPos)) }
            startTicker()
        }
        val updated = _state.value.player
        cloudSyncController.onLocalPlaybackStatusChanged(
            isPlaying = true,
            positionMs = (currentPos * 1000f).toLong().coerceAtLeast(0L),
            durationMs = (updated.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
            speed = updated.playbackSpeed.toDouble(),
        )
    }

    internal fun pauseFromCloudSync(publishStatus: Boolean = true) {
        val p = _state.value.player
        if (!p.isPlaying) return
        playbackPauseGeneration++
        crossfadeActiveUntilMs = 0L
        playbackWatchdog?.cancel()
        updateListenedTime(false)
        clearMixVisual()
        val pausePos = _playbackPositionSec.value
        updateMediaTimeline(positionSec = pausePos, isBuffering = false, bumpEpoch = true)
        _state.update { it.copy(player = it.player.copy(isPlaying = false, positionSec = pausePos)) }
        if (audioPlayer != null) {
            audioPlayer.pause()
        } else {
            tickerJob?.cancel()
        }
        lastPlayedAtMs = currentEpochMillis()
        persistSettingsDebounced()
        if (publishStatus) {
            val updated = _state.value.player
            cloudSyncController.onLocalPlaybackStatusChanged(
                isPlaying = false,
                positionMs = (pausePos * 1000f).toLong().coerceAtLeast(0L),
                durationMs = (updated.currentTrack?.durationMs ?: 0L).coerceAtLeast(0L),
                speed = updated.playbackSpeed.toDouble(),
            )
        }
    }

    internal fun addTracksFromCloudSync(tracks: List<Track>, insertIndex: Int?) {
        if (tracks.isEmpty()) return
        _state.update { st ->
            val p = st.player
            val nextQueue = p.queue.toMutableList()
            val nextIndex: Int
            if (insertIndex != null && insertIndex in 0..nextQueue.size) {
                nextQueue.addAll(insertIndex, tracks)
                nextIndex = if (p.index >= insertIndex && p.index >= 0) p.index + tracks.size else p.index.coerceAtLeast(0)
            } else {
                nextQueue.addAll(tracks)
                nextIndex = if (p.index < 0) 0 else p.index
            }
            if (p.shuffle) {
                shuffleOrder = buildShuffleOrder(nextQueue.size, nextIndex)
            }
            st.copy(player = p.copy(queue = nextQueue, index = nextIndex))
        }
        recomputeActiveDjPlan()
        scheduleNextTrackAnalysisIfNeeded()
        syncHostQueueToRoom()
        cloudSyncController.onLocalStateChanged()
    }

    internal fun syncSystemVolumeFromCloudSync(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        val muted = v <= 0.001f
        _state.update { it.copy(player = it.player.copy(volume = v, muted = muted)) }
        audioPlayer?.setVolume(1f)
        audioPlayer?.setMuted(false)
    }

    internal fun playMirroredCloudTrack(
        track: Track,
        startPositionSec: Float,
        autoPlay: Boolean,
        playbackSpeed: Float,
        crossfadeSec: Float = 0f,
    ) {
        val safeSpeed = playbackSpeed.coerceIn(0.5f, 2.0f)
        audioPlayer?.setPlaybackRate(safeSpeed)
        mirroredLoadingTrackId = track.id
        startTrackPlayback(
            track = track,
            startPositionSec = startPositionSec.coerceAtLeast(0f),
            crossfadeSec = crossfadeSec,
            preservePlayState = true,
            preserveFeedbackState = true,
        )
        val job = streamLoadJob
        if (job != null && job.isActive) {
            job.invokeOnCompletion {
                if (mirroredLoadingTrackId == track.id && streamLoadJob === job) {
                    mirroredLoadingTrackId = null
                }
            }
        } else {
            mirroredLoadingTrackId = null
        }
        if (!autoPlay) {
            audioPlayer?.pause()
        }
    }

    internal fun pauseMirroredCloudAudio() {
        mirroredLoadingTrackId = null
        streamLoadJob?.cancel()
        streamLoadJob = null
        playbackGeneration++
        audioPlayer?.pause()
    }

    internal fun isMirroredLoadInFlight(trackId: String): Boolean =
        streamLoadJob?.isActive == true &&
            (mirroredLoadingTrackId == trackId || _state.value.player.currentTrack?.id == trackId)
}

private fun isTestScopeContext(scope: CoroutineScope): Boolean =
    scope.coroutineContext[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true

internal fun Track.toGuestRequestedTrack(): GuestRequestedTrack = GuestRequestedTrack(
    trackId = id,
    title = title,
    artists = artists.ifBlank { artistList.joinToString(", ") { it.name } },
    albumId = albumId,
    albumTitle = albumTitle,
    durationMs = durationMs,
    cover = cover,
    explicit = explicit,
)

internal fun formatGuestPositionMmSs(positionMs: Long): String {
    val totalSec = positionMs.coerceAtLeast(0L) / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val minStr = if (mins < 10L) "0$mins" else "$mins"
    val secStr = if (secs < 10L) "0$secs" else "$secs"
    return "$minStr:$secStr"
}

internal fun formatGuestActionDescription(
    strings: AppStrings,
    action: GuestActionKind,
    targetPositionMs: Long? = null,
    targetTrackTitle: String? = null,
): String {
    val label = when (action) {
        GuestActionKind.PLAY -> strings.guestActionLabelPlay
        GuestActionKind.PAUSE -> strings.guestActionLabelPause
        GuestActionKind.SEEK -> strings.guestActionLabelSeek
        GuestActionKind.SKIP_NEXT -> strings.guestActionLabelSkipNext
        GuestActionKind.SKIP_PREV -> strings.guestActionLabelSkipPrev
        GuestActionKind.PLAY_TRACK -> strings.guestActionLabelPlayTrack
        GuestActionKind.PLAY_NEXT -> strings.guestActionLabelPlayNext
        GuestActionKind.APPEND_QUEUE -> strings.guestActionLabelAppendQueue
        GuestActionKind.SELECT_QUEUE_INDEX -> strings.guestActionLabelSelectQueue
    }
    return when {
        action == GuestActionKind.SEEK && targetPositionMs != null ->
            "$label (${formatGuestPositionMmSs(targetPositionMs)})"
        !targetTrackTitle.isNullOrBlank() && action in setOf(
            GuestActionKind.PLAY_TRACK,
            GuestActionKind.PLAY_NEXT,
            GuestActionKind.APPEND_QUEUE,
            GuestActionKind.SELECT_QUEUE_INDEX,
        ) -> "$label — $targetTrackTitle"
        else -> label
    }
}
