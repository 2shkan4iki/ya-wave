package com.yawave.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.setSingletonImageLoaderFactory
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.MediaPlaybackBridge
import com.yawave.app.audio.MediaPlaybackControlHandler
import com.yawave.app.audio.MediaPlaybackSnapshot
import com.yawave.app.audio.createAudioPlayer
import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.SloplessService
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.pic
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.ui.GuestActionApprovalDialog
import com.yawave.app.sync.ui.ProximityJoinSheet
import com.yawave.app.sync.ui.SyncRoomScreen
import com.yawave.app.ui.LoginScreen
import com.yawave.app.ui.assets.AssetStore
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.createYaWaveImageLoader
import com.yawave.app.ui.components.LocalAppIconVariant
import com.yawave.app.ui.components.ProvideNoTopOverscroll
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessArtistObserver
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.LocalSloplessTrackObserver
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.widget.WidgetBridge
import com.yawave.app.widget.WidgetCommand
import com.yawave.app.widget.WidgetCommandBus
import com.yawave.app.widget.WidgetQuickItem
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.screens.ArtistPage
import com.yawave.app.ui.screens.ChartPage
import com.yawave.app.ui.screens.CollectionPage
import com.yawave.app.ui.screens.CollectionSectionPage
import com.yawave.app.ui.screens.GridPage
import com.yawave.app.ui.screens.HistoryPage
import com.yawave.app.ui.screens.LandingPage
import com.yawave.app.ui.screens.ListPage
import com.yawave.app.ui.screens.MobileArtistFamiliarScreen
import com.yawave.app.ui.screens.MobileOfflineScreen
import com.yawave.app.ui.screens.ModalOverlay
import com.yawave.app.ui.screens.MyArtistsPage
import com.yawave.app.ui.screens.OnboardingOverlay
import com.yawave.app.ui.screens.SearchPage
import com.yawave.app.ui.screens.SettingsDetailPage
import com.yawave.app.ui.screens.SettingsPage
import com.yawave.app.ui.screens.WavePage
import com.yawave.app.ui.shell.AppRouteTransition
import com.yawave.app.ui.shell.AppShell
import com.yawave.app.ui.shell.Bypass451StartupDialog
import com.yawave.app.ui.shell.LocalRouteScrollReadOnly
import com.yawave.app.ui.shell.LocalRouteScrollRegistry
import com.yawave.app.ui.shell.LocalRouteScrollScopeId
import com.yawave.app.ui.shell.LocalWindowControlsHeight
import com.yawave.app.ui.shell.NowPlayingSyncTracker
import com.yawave.app.ui.shell.RouteScrollRegistry
import com.yawave.app.ui.shell.SplashScreenHost
import com.yawave.app.ui.shell.WINDOW_CONTROLS_HEIGHT
import com.yawave.app.ui.shell.buildPlatformMediaMetadata
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.DeepLinkBus
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.LocalWinterMotion
import com.yawave.app.ui.theme.WinterMotionConfig
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveAccent
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.theme.isNewYearSeasonNow
import com.yawave.app.ui.theme.resolveEffectiveAppIcon
import com.yawave.app.update.AppUpdateManager
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RootOverlaySlice(
    val bypass451: Boolean,
    val showOnboarding: Boolean,
    val lang: String,
    val themeMode: ThemeMode,
    val trackColorAccent: Boolean,
    val accentColorHex: String,
    val currentTrackColor: com.yawave.app.network.model.RgbColor?,
    val isNewYearThemeActive: Boolean,
)

private fun applyInitialNetworkSettings(
    api: YaMusicApi,
    settingsStorage: AppSettingsStorage,
    settings: PersistedSettings,
    onAutoBypass451: () -> Unit = {},
    onError451Detected: (() -> Unit)? = null,
) {
    api.offlineMode = settings.offlineMode
    if (settings.bypass451) {
        when (settings.parsedBypass451Mode()) {
            Bypass451Mode.BuiltIn -> api.setBypass451(true)
            Bypass451Mode.Custom -> {
                val valid = YaMusicApi.normalizeApiProxy(settings.bypass451CustomUrl)
                api.setApiProxy(valid ?: YaMusicApi.BYPASS_451_PROXY_URL)
            }
        }
    }
    api.onAutoBypass451 = {
        val latest = settingsStorage.load()
        if (!latest.bypass451 || !latest.bypass451PromptShown) {
            settingsStorage.save(
                latest.copy(
                    bypass451 = true,
                    bypass451PromptShown = true,
                ),
            )
        }
        onAutoBypass451()
    }
    api.onError451Detected = onError451Detected
}

private class CreatedRuntimeObjects(
    val api: YaMusicApi,
    val audioPlayer: AudioPlayer,
    val storage: TokenStorage,
    val assetStore: AssetStore,
    val connectivityMonitor: PlatformConnectivityMonitor,
    val screenLockMonitor: PlatformScreenLockMonitor,
)

private class DesktopAppRuntime(
    val api: YaMusicApi,
    val audioPlayer: AudioPlayer,
    val storage: TokenStorage,
    val assetStore: AssetStore,
    val authController: AuthController,
    val connectivityMonitor: PlatformConnectivityMonitor,
    val screenLockMonitor: PlatformScreenLockMonitor,
)

/**
 * Process-scoped runtime holder used on Android so audio playback, queue advancement,
 * and MediaSession updates continue uninterrupted when the Activity is destroyed
 * (e.g., when the user swipes the app away from Recents or locks the screen).
 */
private object AndroidProcessRuntime {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var initialized = false
    lateinit var api: YaMusicApi
        private set
    lateinit var audioPlayer: AudioPlayer
        private set
    lateinit var storage: TokenStorage
        private set
    lateinit var settingsStorage: AppSettingsStorage
        private set
    private lateinit var connectivityMonitor: PlatformConnectivityMonitor
    private var connectivityJob: Job? = null
    private lateinit var screenLockMonitor: PlatformScreenLockMonitor
    private var screenLockJob: Job? = null
    lateinit var assetStore: AssetStore
        private set
    lateinit var authController: AuthController
        private set

    private var currentStoreKey: Pair<Long?, Int>? = null
    private var currentStore: AppStore? = null
    private var mediaBridgeJob: Job? = null
    private var widgetQuickItemsJob: Job? = null
    private var widgetCommandJob: Job? = null
    private var onReloadCallback: (() -> Unit)? = null
    private var initJob: Deferred<Unit>? = null
    private var onAutoBypass451Callback: (() -> Unit)? = null
    private var onError451DetectedCallback: (() -> Unit)? = null

    @Volatile
    var error451Detected: Boolean = false
        private set

    fun isInitialized(): Boolean = initialized

    fun setOnReloadCallback(callback: (() -> Unit)?) {
        onReloadCallback = callback
    }

    fun setOnAutoBypass451(callback: (() -> Unit)?) {
        onAutoBypass451Callback = callback
    }

    fun setOnError451Detected(callback: (() -> Unit)?) {
        onError451DetectedCallback = callback
        if (callback != null && error451Detected) {
            callback()
        }
    }

    fun clearError451Detected() {
        error451Detected = false
    }

    suspend fun ensureInitialized(
        platformName: String,
        initialSettingsStorage: AppSettingsStorage,
        initialSettings: PersistedSettings,
        onAutoBypass451: () -> Unit,
        onError451Detected: () -> Unit,
    ) {
        onAutoBypass451Callback = onAutoBypass451
        onError451DetectedCallback = onError451Detected
        if (initialized) return
        val job = initJob ?: scope.async {
            if (initialized) return@async
            val created = withContext(offlineIoDispatcher) {
                val createdStorage = createTokenStorage()
                val createdApi = YaMusicApi(deviceIdProvider = createdStorage::getOrCreateDeviceId)
                val createdAudioPlayer = try {
                    createAudioPlayer()
                } catch (t: Throwable) {
                    runCatching { createdApi.close() }
                    throw t
                }
                try {
                    CreatedRuntimeObjects(
                        api = createdApi,
                        audioPlayer = createdAudioPlayer,
                        storage = createdStorage,
                        assetStore = AssetStore(createdApi.client),
                        connectivityMonitor = createPlatformConnectivityMonitor(),
                        screenLockMonitor = createPlatformScreenLockMonitor(),
                    )
                } catch (t: Throwable) {
                    runCatching { createdAudioPlayer.release() }
                    runCatching { createdApi.close() }
                    throw t
                }
            }
            api = created.api
            SloplessService.setSharedClient(api.client)
            FckCensorService.setSharedClient(api.client)
            audioPlayer = created.audioPlayer
            storage = created.storage
            settingsStorage = initialSettingsStorage
            connectivityMonitor = created.connectivityMonitor
            screenLockMonitor = created.screenLockMonitor
            assetStore = created.assetStore
            applyInitialNetworkSettings(
                api = api,
                settingsStorage = settingsStorage,
                settings = initialSettings,
                onAutoBypass451 = {
                    error451Detected = false
                    onAutoBypass451Callback?.invoke()
                },
                onError451Detected = {
                    error451Detected = true
                    onError451DetectedCallback?.invoke()
                },
            )
            authController = AuthController(
                api = api,
                storage = storage,
                platformName = platformName,
                scope = scope,
            )
            initialized = true

            connectivityMonitor.start()
            screenLockMonitor.start()
            var initialAssetsLoaded = false
            connectivityJob = scope.launch {
                connectivityMonitor.networkAvailable.collect { available ->
                    currentStore?.updateNetworkAvailability(available)
                    if (currentStore == null) {
                        api.offlineMode = settingsStorage.load().offlineMode
                    }
                    if (available && !api.offlineMode) {
                        initialAssetsLoaded = true
                        launch { assetStore.loadSprite() }
                        launch { assetStore.loadFonts() }
                    }
                }
            }
            screenLockJob = scope.launch {
                screenLockMonitor.isScreenLocked.collect { locked ->
                    currentStore?.updateScreenLocked(locked)
                }
            }
            if (!initialAssetsLoaded) {
                scope.launch { assetStore.loadSprite() }
                scope.launch { assetStore.loadFonts() }
            }
        }.also { createdJob ->
            initJob = createdJob
            createdJob.invokeOnCompletion { cause ->
                if (cause != null && initJob === createdJob) {
                    initJob = null
                }
            }
        }
        job.await()
    }

    fun getOrCreateStore(
        accountStatus: AccountStatusResult,
        reloadNonce: Int,
        onReloadApp: () -> Unit,
        statusVerified: Boolean = true,
        onAccountStatusRefreshed: ((AccountStatusResult) -> Unit)? = null,
    ): AppStore {
        onReloadCallback = onReloadApp
        val key = accountStatus.account?.uid to reloadNonce
        val existing = currentStore
        if (existing != null && currentStoreKey == key) {
            existing.updateAccountStatus(accountStatus, verified = statusVerified)
            return existing
        }
        mediaBridgeJob?.cancel()
        widgetQuickItemsJob?.cancel()
        widgetCommandJob?.cancel()
        existing?.release()

        val store = AppStore(
            api = api,
            scope = scope,
            initialAccount = accountStatus,
            audioPlayer = audioPlayer,
            settingsStorage = settingsStorage,
            initialNetworkAvailable = connectivityMonitor.networkAvailable.value,
            initialScreenLocked = screenLockMonitor.isCurrentlyScreenLocked(),
            isScreenLockedProvider = { screenLockMonitor.isCurrentlyScreenLocked() },
            onReloadApp = { onReloadCallback?.invoke() },
            initialStatusVerified = statusVerified,
            onAccountStatusRefreshed = onAccountStatusRefreshed,
        )
        currentStore = store
        currentStoreKey = key

        bindMediaBridge(store)
        com.yawave.app.network.OfflineDownloadBridge.bindCancelHandler {
            store.cancelAllOfflineDownloads()
        }
        com.yawave.app.network.OfflineDownloadBridge.bindResumeHandler {
            store.resumeManualOfflineDownloads()
        }
        scope.launch { store.bootstrap() }
        return store
    }

    private fun bindMediaBridge(store: AppStore) {
        val syncTracker = NowPlayingSyncTracker(driftThresholdMs = 900L)
        MediaPlaybackBridge.bindControls(
            createMediaPlaybackControlHandler(store, onSeekSync = syncTracker::requestForceSync),
        )
        mediaBridgeJob = scope.launch {
            val mediaPlayerFlow = store.state
                .map { st ->
                    val p = st.player
                    val track = p.currentTrack
                    val isLiked = track != null && (
                        track.id in st.likedTrackIds ||
                            track.id.substringBefore(':') in st.likedTrackIds
                        )
                    val queueFlags = (if (p.queue.isNotEmpty()) 1 else 0) or
                        (if (p.queue.size > 1) 2 else 0) or
                        (if (p.index + 1 < p.queue.size) 4 else 0)
                    Triple(
                        Triple(track, p.isPlaying, isLiked),
                        Triple(queueFlags, p.isWaveQueue, p.repeatMode),
                        p.shuffle,
                    )
                }
                .distinctUntilChanged()
            kotlinx.coroutines.flow.combine(mediaPlayerFlow, store.mediaTimeline) { projected, timeline ->
                projected to timeline
            }.collect { (projected, timeline) ->
                val (trackPlayingLiked, flagsWaveRepeat, shuffle) = projected
                val (track, isPlaying, isLiked) = trackPlayingLiked
                if (track == null) {
                    if (syncTracker.shouldPublish(null)) {
                        MediaPlaybackBridge.updatePlayback(null)
                    }
                    return@collect
                }
                val (queueFlags, isWaveQueue, repeatMode) = flagsWaveRepeat
                val hasQueue = (queueFlags and 1) != 0
                val hasMultiple = (queueFlags and 2) != 0
                val hasNext = (queueFlags and 4) != 0
                val projectedQueue = when {
                    !hasQueue -> emptyList()
                    !hasMultiple -> listOf(track)
                    else -> listOf(track, track)
                }
                val projectedIndex = when {
                    !hasQueue -> -1
                    !hasMultiple || hasNext -> 0
                    else -> 1
                }
                val projectedPlayer = com.yawave.app.ui.state.PlayerUiState(
                    queue = projectedQueue,
                    index = projectedIndex,
                    isPlaying = isPlaying,
                    positionSec = timeline.positionSec,
                    isWaveQueue = isWaveQueue,
                    repeatMode = repeatMode,
                    shuffle = shuffle,
                )
                val meta = buildPlatformMediaMetadata(
                    player = projectedPlayer,
                    isLiked = isLiked,
                    positionSecOverride = timeline.positionSec,
                    playbackRate = timeline.playbackRate,
                    isBuffering = timeline.isBuffering,
                    syncEpoch = timeline.syncEpoch,
                )
                if (syncTracker.shouldPublish(meta) && meta != null) {
                    val coverUrl = track.cover?.takeIf { it.isNotBlank() }?.let { pic(it, 300) }
                    MediaPlaybackBridge.updatePlayback(
                        MediaPlaybackSnapshot(
                            trackId = track.id,
                            title = track.title,
                            artist = track.artists,
                            album = track.albumTitle,
                            coverUrl = coverUrl,
                            durationMs = track.durationMs,
                            positionMs = meta.positionMs,
                            isPlaying = isPlaying,
                            isLiked = isLiked,
                            playbackRate = meta.playbackRate,
                            isBuffering = meta.isBuffering,
                        ),
                    )
                }
            }
        }
        widgetQuickItemsJob?.cancel()
        widgetQuickItemsJob = scope.launch {
            store.state
                .distinctUntilChanged { old, new ->
                    old.resolvedLikesCover == new.resolvedLikesCover &&
                        old.pins === new.pins &&
                        old.history === new.history &&
                        old.userPlaylists === new.userPlaylists &&
                        old.collection.data === new.collection.data &&
                        old.downloadedPlaylists === new.downloadedPlaylists
                }
                .map(::buildWidgetQuickItems)
                .distinctUntilChanged()
                .collect { items ->
                    WidgetBridge.updateQuickItems(items)
                }
        }
        widgetCommandJob?.cancel()
        widgetCommandJob = scope.launch {
            WidgetCommandBus.pendingCommand.collect { cmd ->
                if (cmd != null && WidgetCommandBus.consume(cmd) != null) {
                    executeWidgetCommand(store, cmd)
                }
            }
        }
    }

    private fun executeWidgetCommand(store: AppStore, cmd: WidgetCommand) {
        when (cmd) {
            WidgetCommand.PlayPause -> {
                if (store.state.value.player.currentTrack != null) {
                    store.togglePlayPause()
                } else {
                    store.playWave()
                }
            }
            WidgetCommand.Next -> {
                if (store.state.value.player.currentTrack != null) {
                    store.nextTrack()
                } else {
                    store.playWave()
                }
            }
            WidgetCommand.ToggleLike -> {
                store.state.value.player.currentTrack?.let(store::toggleLike)
            }
            is WidgetCommand.PlayTarget -> {
                val target = cmd.target.trim()
                if (target.isEmpty() || target == "wave") {
                    store.playWave()
                } else {
                    store.playTarget(target, cmd.title)
                }
            }
        }
    }

    private fun buildWidgetQuickItems(st: AppUiState): List<WidgetQuickItem> {
        val result = ArrayList<WidgetQuickItem>(5)
        val seenTargets = HashSet<String>(8)

        fun normalizeTarget(raw: String): String = raw.trim().lowercase()
        fun isPlayableTarget(raw: String): Boolean {
            val t = raw.trim()
            return t.startsWith("playlist:") ||
                t.startsWith("playlist-uuid:") ||
                t.startsWith("album:") ||
                t.startsWith("wave:") ||
                t.startsWith("station:") ||
                t.startsWith("artist:")
        }
        fun addItem(target: String, title: String, rawCover: String?, kind: String) {
            if (result.size >= 5) return
            val t = target.trim()
            if (t.isEmpty()) return
            val norm = normalizeTarget(t)
            if (norm == "wave" || norm == "likes" || isLikesTarget(t)) return
            if (!seenTargets.add(norm)) return
            val coverUrl = rawCover?.takeIf { it.isNotBlank() }?.let { pic(it, 200) }
            result += WidgetQuickItem(
                id = norm,
                title = title.ifBlank { t },
                target = t,
                coverUrl = coverUrl,
                kind = kind,
            )
        }

        // Slot 0: My Wave
        result += WidgetQuickItem(
            id = "wave",
            title = "Моя волна",
            target = "wave",
            coverUrl = null,
            kind = "wave",
        )
        seenTargets.add("wave")

        // Slot 1: Liked
        val likesCoverUrl = st.resolvedLikesCover?.takeIf { it.isNotBlank() }?.let { pic(it, 200) }
        result += WidgetQuickItem(
            id = "likes",
            title = "Мне нравится",
            target = "likes",
            coverUrl = likesCoverUrl,
            kind = "likes",
        )
        seenTargets.add("likes")

        // Slots 2..4: prioritize items with covers from pins, history, userPlaylists, collection, downloadedPlaylists
        st.pins.filter { isPlayableTarget(it.target) && !it.cover.isNullOrBlank() }.forEach { pin ->
            addItem(pin.target, pin.title, pin.cover, "pin")
        }
        st.history.days.asSequence()
            .flatMap { it.groups.asSequence() }
            .filter { isPlayableTarget(it.target) && !it.cover.isNullOrBlank() }
            .forEach { group ->
                addItem(group.target, group.title, group.cover, group.kind.name.lowercase())
            }
        st.userPlaylists.filter { it.uid.isNotBlank() && it.kind.isNotBlank() && it.covers.any { c -> c.isNotBlank() } }
            .forEach { pl ->
                addItem("playlist:${pl.uid}:${pl.kind}", pl.title, pl.covers.firstOrNull { it.isNotBlank() }, "playlist")
            }
        st.collection.data?.playlistTabs?.asSequence()
            ?.flatMap { it.second.asSequence() }
            ?.filter { it.uid.isNotBlank() && it.kind.isNotBlank() && it.covers.any { c -> c.isNotBlank() } }
            ?.forEach { pl ->
                addItem("playlist:${pl.uid}:${pl.kind}", pl.title, pl.covers.firstOrNull { it.isNotBlank() }, "playlist")
            }
        st.collection.data?.albumTabs?.asSequence()
            ?.flatMap { it.second.asSequence() }
            ?.filter { it.id.isNotBlank() && !it.cover.isNullOrBlank() }
            ?.forEach { alb ->
                addItem("album:${alb.id}", alb.title, alb.cover, "album")
            }
        st.downloadedPlaylists.filter { !it.isLikes && isPlayableTarget(it.target) && it.cover.isNotBlank() }
            .forEach { pl ->
                addItem(pl.target, pl.title, pl.cover, "playlist")
            }

        // Second pass: allow playable items without covers if still fewer than 5
        if (result.size < 5) {
            st.pins.filter { isPlayableTarget(it.target) }.forEach { pin ->
                addItem(pin.target, pin.title, pin.cover, "pin")
            }
            st.userPlaylists.filter { it.uid.isNotBlank() && it.kind.isNotBlank() }.forEach { pl ->
                addItem("playlist:${pl.uid}:${pl.kind}", pl.title, pl.covers.firstOrNull { it.isNotBlank() }, "playlist")
            }
            st.downloadedPlaylists.filter { !it.isLikes && isPlayableTarget(it.target) }.forEach { pl ->
                addItem(pl.target, pl.title, pl.cover, "playlist")
            }
        }
        return result
    }

    fun onLogout() {
        mediaBridgeJob?.cancel()
        mediaBridgeJob = null
        widgetQuickItemsJob?.cancel()
        widgetQuickItemsJob = null
        widgetCommandJob?.cancel()
        widgetCommandJob = null
        MediaPlaybackBridge.bindControls(null)
        MediaPlaybackBridge.stopService()
        WidgetBridge.updateQuickItems(emptyList())
        currentStore?.pause()
        currentStore?.release()
        currentStore = null
        currentStoreKey = null
        authController.logout()
    }

    fun trimMemoryCaches() {
        currentStore?.trimMemoryCaches()
        com.yawave.app.ui.components.MobileWaveBlobCache.clear()
    }
}

fun trimAndroidRuntimeMemoryCaches() {
    AndroidProcessRuntime.trimMemoryCaches()
}

@Composable
@Preview
fun App(
    onStoreChanged: (AppStore?) -> Unit = {},
    windowControls: (@Composable (hasSidebar: Boolean, darkBackground: Boolean) -> Unit)? = null,
    isWindowVisible: Boolean = true,
) {
    val platform = remember { getPlatform() }
    val isAndroid = platform.isAndroid
    // Desktop playback and queue advancement must not wait for a hidden window to draw a frame.
    val composeScope = rememberCoroutineScope {
        if (platform.isMobile) kotlin.coroutines.EmptyCoroutineContext else Dispatchers.Main.immediate
    }
    val settingsStorage = remember(isAndroid) {
        if (isAndroid && AndroidProcessRuntime.isInitialized()) {
            AndroidProcessRuntime.settingsStorage
        } else {
            createAppSettingsStorage()
        }
    }
    val initialSettings = remember(settingsStorage) { settingsStorage.load() }
    val initialStrings = remember(initialSettings) { stringsForLang(initialSettings.lang) }
    val initialIsNewYearTheme = remember(initialSettings) {
        initialSettings.devForceNewYearTheme ?: (isNewYearSeasonNow() && initialSettings.newYearThemeEnabled)
    }
    val initialIconVariant = remember(initialSettings, initialIsNewYearTheme) {
        resolveEffectiveAppIcon(
            appIcon = initialSettings.parsedAppIcon(),
            appIconUserSelected = initialSettings.appIconUserSelected,
            isNewYearThemeActive = initialIsNewYearTheme,
        )
    }
    val (initialCustomAccent, initialAccent) = remember(initialSettings) {
        ColorExtractor.resolveEffectiveAccent(
            trackColorAccent = false,
            accentColorHex = initialSettings.accentColorHex,
            trackColor = null,
        )
    }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val initialDark = remember(initialSettings, systemDark) {
        when (initialSettings.parsedThemeMode()) {
            ThemeMode.Dark -> true
            ThemeMode.Light -> false
            ThemeMode.System -> systemDark
        }
    }

    var mountContent by remember { mutableStateOf(false) }
    var splashFinished by remember { mutableStateOf(false) }
    var error451Detected by remember {
        mutableStateOf(isAndroid && AndroidProcessRuntime.isInitialized() && AndroidProcessRuntime.error451Detected)
    }
    var bypass451DialogDismissed by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    val activeAppStoreState = remember { mutableStateOf<AppStore?>(null) }
    val activeAppStoreForRoot = activeAppStoreState.value
    val rootOverlayFlow = remember(activeAppStoreForRoot) {
        activeAppStoreForRoot?.state?.map { st ->
            RootOverlaySlice(
                bypass451 = st.bypass451,
                showOnboarding = st.showOnboarding,
                lang = st.lang,
                themeMode = st.themeMode,
                trackColorAccent = st.trackColorAccent,
                accentColorHex = st.accentColorHex,
                currentTrackColor = st.player.currentTrack?.color,
                isNewYearThemeActive = st.isNewYearThemeActive,
            )
        }?.distinctUntilChanged()
    }
    val initialRootOverlay = remember(activeAppStoreForRoot) {
        activeAppStoreForRoot?.state?.value?.let { st ->
            RootOverlaySlice(
                bypass451 = st.bypass451,
                showOnboarding = st.showOnboarding,
                lang = st.lang,
                themeMode = st.themeMode,
                trackColorAccent = st.trackColorAccent,
                accentColorHex = st.accentColorHex,
                currentTrackColor = st.player.currentTrack?.color,
                isNewYearThemeActive = st.isNewYearThemeActive,
            )
        }
    }
    val rootOverlaySlice = rootOverlayFlow?.collectAsState(initial = initialRootOverlay)?.value
    val effectiveThemeMode = rootOverlaySlice?.themeMode ?: initialSettings.parsedThemeMode()
    LaunchedEffect(effectiveThemeMode) {
        applyPlatformTheme(effectiveThemeMode)
    }

    var androidReady by remember(isAndroid) {
        mutableStateOf(isAndroid && AndroidProcessRuntime.isInitialized())
    }
    var desktopRuntime by remember(isAndroid) { mutableStateOf<DesktopAppRuntime?>(null) }

    if (isAndroid) {
        DisposableEffect(Unit) {
            AndroidProcessRuntime.setOnAutoBypass451 {
                composeScope.launch {
                    error451Detected = false
                }
            }
            AndroidProcessRuntime.setOnError451Detected {
                composeScope.launch {
                    error451Detected = true
                }
            }
            onDispose {
                AndroidProcessRuntime.setOnReloadCallback(null)
                AndroidProcessRuntime.setOnAutoBypass451(null)
                AndroidProcessRuntime.setOnError451Detected(null)
            }
        }
    } else {
        DisposableEffect(desktopRuntime) {
            val rt = desktopRuntime ?: return@DisposableEffect onDispose {}
            SloplessService.setSharedClient(rt.api.client)
            FckCensorService.setSharedClient(rt.api.client)
            onDispose {
                SloplessService.setSharedClient(null)
                FckCensorService.setSharedClient(null)
                rt.connectivityMonitor.stop()
                rt.screenLockMonitor.stop()
                rt.audioPlayer.release()
                rt.api.close()
            }
        }
        LaunchedEffect(desktopRuntime) {
            val rt = desktopRuntime ?: return@LaunchedEffect
            withContext(offlineIoDispatcher) {
                rt.connectivityMonitor.start()
                rt.screenLockMonitor.start()
            }
            launch { rt.assetStore.loadSprite() }
            launch { rt.assetStore.loadFonts() }
            rt.connectivityMonitor.networkAvailable.collect { available ->
                if (rt.authController.state.value !is AuthUiState.Authenticated) {
                    rt.api.offlineMode = settingsStorage.load().offlineMode
                }
                if (available && !rt.api.offlineMode) {
                    launch { rt.assetStore.loadSprite() }
                    launch { rt.assetStore.loadFonts() }
                }
            }
        }
    }

    LaunchedEffect(isAndroid) {
        if (isAndroid) {
            if (!AndroidProcessRuntime.isInitialized()) {
                // Let SplashScreenHost paint Frame 1 before initializing heavy runtime objects.
                withFrameNanos { }
                AndroidProcessRuntime.ensureInitialized(
                    platformName = platform.name,
                    initialSettingsStorage = settingsStorage,
                    initialSettings = initialSettings,
                    onAutoBypass451 = {
                        composeScope.launch {
                            error451Detected = false
                        }
                    },
                    onError451Detected = {
                        composeScope.launch {
                            error451Detected = true
                        }
                    },
                )
                androidReady = true
            }
        } else if (desktopRuntime == null) {
            // Let SplashScreenHost paint Frame 1 before scanning PATH / loading token storage.
            withFrameNanos { }
            val created = withContext(NonCancellable + offlineIoDispatcher) {
                val createdStorage = createTokenStorage()
                val createdApi = YaMusicApi(deviceIdProvider = createdStorage::getOrCreateDeviceId)
                val createdAudioPlayer = try {
                    createAudioPlayer()
                } catch (t: Throwable) {
                    runCatching { createdApi.close() }
                    throw t
                }
                try {
                    CreatedRuntimeObjects(
                        api = createdApi,
                        audioPlayer = createdAudioPlayer,
                        storage = createdStorage,
                        assetStore = AssetStore(createdApi.client),
                        connectivityMonitor = createPlatformConnectivityMonitor(),
                        screenLockMonitor = createPlatformScreenLockMonitor(),
                    )
                } catch (t: Throwable) {
                    runCatching { createdAudioPlayer.release() }
                    runCatching { createdApi.close() }
                    throw t
                }
            }
            if (!isActive) {
                runCatching { created.audioPlayer.release() }
                runCatching { created.api.close() }
                throw CancellationException("Desktop runtime creation cancelled")
            }
            applyInitialNetworkSettings(
                api = created.api,
                settingsStorage = settingsStorage,
                settings = initialSettings,
                onAutoBypass451 = {
                    composeScope.launch {
                        error451Detected = false
                    }
                },
                onError451Detected = {
                    composeScope.launch {
                        error451Detected = true
                    }
                },
            )
            val authController = AuthController(
                api = created.api,
                storage = created.storage,
                platformName = platform.name,
                scope = composeScope,
            )
            desktopRuntime = DesktopAppRuntime(
                api = created.api,
                audioPlayer = created.audioPlayer,
                storage = created.storage,
                assetStore = created.assetStore,
                authController = authController,
                connectivityMonitor = created.connectivityMonitor,
                screenLockMonitor = created.screenLockMonitor,
            )
        }
    }

    val scope = if (isAndroid) AndroidProcessRuntime.scope else composeScope
    val api = if (isAndroid && androidReady) AndroidProcessRuntime.api else desktopRuntime?.api
    val audioPlayer = if (isAndroid && androidReady) AndroidProcessRuntime.audioPlayer else desktopRuntime?.audioPlayer
    val assetStore = if (isAndroid && androidReady) AndroidProcessRuntime.assetStore else desktopRuntime?.assetStore
    val authController = if (isAndroid && androidReady) AndroidProcessRuntime.authController else desktopRuntime?.authController
    val connectivityMonitor = if (isAndroid) null else desktopRuntime?.connectivityMonitor
    val screenLockMonitor = if (isAndroid) null else desktopRuntime?.screenLockMonitor
    val windowControlsHeight = if (windowControls == null) 0.dp else WINDOW_CONTROLS_HEIGHT

    if (api != null && audioPlayer != null && assetStore != null && authController != null) {
        setSingletonImageLoaderFactory { context ->
            createYaWaveImageLoader(context, api.client)
        }
        AppStoreLifecycle(
            isAndroid = isAndroid,
            api = api,
            audioPlayer = audioPlayer,
            authController = authController,
            settingsStorage = settingsStorage,
            scope = scope,
            connectivityMonitor = connectivityMonitor,
            screenLockMonitor = screenLockMonitor,
            reloadNonce = reloadNonce,
            onReloadApp = { reloadNonce++ },
            onActiveStoreSet = { activeAppStoreState.value = it },
            onActiveStoreCleared = { disposed ->
                if (activeAppStoreState.value === disposed) {
                    activeAppStoreState.value = null
                }
            },
            onStoreChanged = onStoreChanged,
        )
    }

    ProvideNoTopOverscroll {
    CompositionLocalProvider(
        LocalLightMode provides initialSettings.lightMode,
        LocalWinterMotion provides WinterMotionConfig(
            animate = initialSettings.waveMotion && !initialSettings.lightMode,
            smoothMotion = initialSettings.smoothMotion && !initialSettings.lightMode,
        ),
    ) {
        SplashScreenHost(
            dark = initialDark,
            iconVariant = initialIconVariant,
            isWinter = initialIsNewYearTheme,
            smoothMotion = initialSettings.smoothMotion,
            onReadyToMountContent = { mountContent = true },
            onFinished = { splashFinished = true },
        ) {
            if (!mountContent || api == null || audioPlayer == null || assetStore == null || authController == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (initialDark) {
                                Color(initialIconVariant.bgEdgeHex)
                            } else if (initialIsNewYearTheme) {
                                WinterPalette.LightBaseBg
                            } else {
                                Color(0xFFF5F5F5)
                            },
                        ),
                )
                return@SplashScreenHost
            }

            val sprite by assetStore.sprite.collectAsState()
            val fonts by assetStore.fonts.collectAsState()
            val authState by authController.state.collectAsState()
            val activeAppStore = activeAppStoreState.value

            CompositionLocalProvider(
                LocalSpriteSheet provides sprite,
                LocalStrings provides initialStrings,
                LocalWindowControlsHeight provides windowControlsHeight,
                LocalAppIconVariant provides initialIconVariant,
            ) {
                when (val state = authState) {
                    AuthUiState.CheckingSession -> {
                        YaWaveTheme(
                            dark = initialDark,
                            customAccent = initialCustomAccent,
                            isNewYearTheme = initialIsNewYearTheme,
                            accent = initialAccent,
                            bodyFontFamily = fonts.body,
                            headlineFontFamily = fonts.headline,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledBasic),
                                contentAlignment = Alignment.Center,
                            ) {
                                YaSpinner(color = Color(initialIconVariant.waveMidHex))
                            }
                            windowControls?.invoke(false, initialDark)
                        }
                    }

                    is AuthUiState.LoggedOut -> {
                        YaWaveTheme(
                            dark = initialDark,
                            customAccent = initialCustomAccent,
                            isNewYearTheme = initialIsNewYearTheme,
                            accent = initialAccent,
                            bodyFontFamily = fonts.body,
                            headlineFontFamily = fonts.headline,
                        ) {
                            LoginScreen(
                                state = state,
                                onStartDeviceFlow = authController::startDeviceFlow,
                                onCancelDeviceFlow = authController::cancelDeviceFlow,
                                onOpenVerificationUrl = authController::openVerificationPage,
                            )
                            windowControls?.invoke(false, initialDark)
                        }
                    }

                    is AuthUiState.Authenticated -> {
                        val appStore = activeAppStore
                        if (appStore == null) {
                            YaWaveTheme(
                                dark = initialDark,
                                customAccent = initialCustomAccent,
                                isNewYearTheme = initialIsNewYearTheme,
                                accent = initialAccent,
                                bodyFontFamily = fonts.body,
                                headlineFontFamily = fonts.headline,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledBasic),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    YaSpinner(color = Color(initialIconVariant.waveMidHex))
                                }
                                windowControls?.invoke(false, initialDark)
                            }
                        } else {
                            val handleLogout: () -> Unit = if (isAndroid) {
                                AndroidProcessRuntime::onLogout
                            } else {
                                authController::logout
                            }
                            val lifecycleOwner = LocalLifecycleOwner.current
                            LaunchedEffect(appStore, isWindowVisible) {
                                BassMeterBus.uiVisible = isWindowVisible
                                appStore.onAppVisibilityChanged(isWindowVisible)
                            }
                            DisposableEffect(appStore, lifecycleOwner) {
                                BassMeterBus.uiVisible = isWindowVisible
                                appStore.onAppVisibilityChanged(isWindowVisible)
                                val observer = LifecycleEventObserver { _, event ->
                                    when (event) {
                                        Lifecycle.Event.ON_START -> {
                                            BassMeterBus.uiVisible = isWindowVisible
                                            appStore.onAppVisibilityChanged(isWindowVisible)
                                        }
                                        Lifecycle.Event.ON_RESUME -> {
                                            BassMeterBus.uiVisible = isWindowVisible
                                            appStore.onAppVisibilityChanged(isWindowVisible)
                                            appStore.refreshSeasonalTheme()
                                            appStore.refreshOfflineDownloads()
                                            appStore.refreshAccountStatusIfStale()
                                            com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
                                            appStore.syncRoomController.setAppForeground(true)
                                            appStore.cloudSyncController.setAppForeground(true)
                                        }
                                        Lifecycle.Event.ON_PAUSE -> {
                                            appStore.syncRoomController.setAppForeground(false)
                                            appStore.cloudSyncController.setAppForeground(false)
                                        }
                                        Lifecycle.Event.ON_STOP -> {
                                            BassMeterBus.uiVisible = false
                                            appStore.onAppVisibilityChanged(false)
                                            appStore.cloudSyncController.setAppForeground(false)
                                        }
                                        else -> Unit
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                onDispose {
                                    lifecycleOwner.lifecycle.removeObserver(observer)
                                    BassMeterBus.uiVisible = false
                                    appStore.onAppVisibilityChanged(false)
                                    appStore.syncRoomController.setAppForeground(false)
                                    appStore.cloudSyncController.setAppForeground(false)
                                }
                            }
                            val uiState by appStore.state.collectAsState()
                            val proximityCandidate by appStore.syncRoomController.proximityCandidate.collectAsState()
                            val pendingHostRequests by appStore.syncRoomController.pendingHostRequests.collectAsState()
                            LaunchedEffect(assetStore, uiState.offlineMode) {
                                if (!uiState.offlineMode) {
                                    launch { assetStore.loadSprite() }
                                    launch { assetStore.loadFonts() }
                                }
                            }
                            LaunchedEffect(api, uiState.offlineMode, uiState.networkAvailable) {
                                if (!uiState.offlineMode && uiState.networkAvailable) {
                                    AppUpdateManager.checkForUpdatesIfIdle(api.client)
                                }
                            }

                            val effectiveDark = when (uiState.themeMode) {
                                ThemeMode.Dark -> true
                                ThemeMode.Light -> false
                                ThemeMode.System -> systemDark
                            }

                            val strings = remember(uiState.lang) { stringsForLang(uiState.lang) }
                            val (effectiveCustomAccent, effectiveAccent) = remember(
                                uiState.trackColorAccent,
                                uiState.accentColorHex,
                                uiState.player.currentTrack?.color,
                            ) {
                                ColorExtractor.resolveEffectiveAccent(
                                    trackColorAccent = uiState.trackColorAccent,
                                    accentColorHex = uiState.accentColorHex,
                                    trackColor = uiState.player.currentTrack?.color,
                                )
                            }

                            val scrollRegistry = remember { RouteScrollRegistry() }
                            LaunchedEffect(uiState.routeEntryId) {
                                val evicted = appStore.drainEvictedRouteEntryIds()
                                if (evicted.isNotEmpty()) {
                                    evicted.forEach(scrollRegistry::evictScope)
                                }
                            }
                            val sloplessObserver = remember(uiState.sloplessEnabled, appStore) {
                                if (uiState.sloplessEnabled) appStore::observeTrackForSlopless else null
                            }
                            val sloplessArtistObserver = remember(uiState.sloplessEnabled, appStore) {
                                if (uiState.sloplessEnabled) appStore::observeArtistIdForSlopless else null
                            }

                            CompositionLocalProvider(
                                LocalStrings provides strings,
                                LocalSloplessAiTrackIds provides if (uiState.sloplessEnabled) uiState.sloplessAiTrackIds else emptySet(),
                                LocalSloplessAiArtistIds provides if (uiState.sloplessEnabled) uiState.sloplessAiArtistIds else emptySet(),
                                LocalSloplessHideFromLists provides (uiState.sloplessEnabled && uiState.sloplessHideFromLists),
                                LocalSloplessTrackObserver provides sloplessObserver,
                                LocalSloplessArtistObserver provides sloplessArtistObserver,
                                LocalRouteScrollRegistry provides scrollRegistry,
                                LocalAppIconVariant provides uiState.effectiveAppIcon,
                                LocalLightMode provides uiState.effectiveLightMode,
                                LocalWinterMotion provides WinterMotionConfig(
                                    animate = uiState.waveMotion && !uiState.effectiveLightMode,
                                    smoothMotion = uiState.smoothMotion && !uiState.effectiveLightMode,
                                ),
                            ) {
                                YaWaveTheme(
                                    dark = effectiveDark,
                                    customAccent = effectiveCustomAccent,
                                    isNewYearTheme = uiState.isNewYearThemeActive,
                                    accent = effectiveAccent,
                                    bodyFontFamily = fonts.body,
                                    headlineFontFamily = fonts.headline,
                                ) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AppShell(
                                            state = uiState,
                                            store = appStore,
                                            onLogout = handleLogout,
                                            pageContent = { narrow ->
                                                AppRouteTransition(
                                                    targetRoute = uiState.route,
                                                    direction = uiState.navDirection,
                                                    skipAnimation = uiState.skipNextRouteAnimation || uiState.effectiveLightMode,
                                                    narrow = narrow,
                                                ) { route ->
                                                    val isCurrent = route == uiState.route
                                                    val routeState = if (isCurrent) uiState else uiState.stateForRoute(route)
                                                    val slotScopeId = remember { mutableLongStateOf(uiState.routeEntryId) }
                                                    if (isCurrent) {
                                                        slotScopeId.longValue = uiState.routeEntryId
                                                    }
                                                    val scopeId = slotScopeId.longValue
                                                    CompositionLocalProvider(
                                                        LocalRouteScrollReadOnly provides !isCurrent,
                                                        LocalRouteScrollScopeId provides scopeId,
                                                    ) {
                                                        RenderRoute(
                                                            route = route,
                                                            uiState = routeState,
                                                            appStore = appStore,
                                                            onLogout = handleLogout,
                                                            narrow = narrow,
                                                        )
                                                    }
                                                }
                                            },
                                            previousPageContent = uiState.previousRoute?.let { prev ->
                                                {
                                                    CompositionLocalProvider(
                                                        LocalRouteScrollReadOnly provides true,
                                                        LocalRouteScrollScopeId provides (uiState.previousRouteEntryId ?: 0L),
                                                    ) {
                                                        RenderRoute(
                                                            route = prev,
                                                            uiState = uiState.stateForRoute(prev),
                                                            appStore = appStore,
                                                            onLogout = handleLogout,
                                                            narrow = true,
                                                        )
                                                    }
                                                }
                                            },
                                            modalOverlay = { modal, logout ->
                                                ModalOverlay(modal = modal, state = uiState, store = appStore, onLogout = logout)
                                            },
                                        )
                                        AnimatedVisibility(
                                            visible = uiState.showOnboarding,
                                            enter = fadeIn(tween(durationMillis = 220)),
                                            exit = fadeOut(tween(durationMillis = 180)),
                                        ) {
                                            OnboardingOverlay(
                                                state = uiState,
                                                store = appStore,
                                            )
                                        }
                                        val activeProximityCandidate = proximityCandidate
                                        if (splashFinished && uiState.offlineRoomEnabled && !uiState.showOnboarding && activeProximityCandidate != null) {
                                            ProximityJoinSheet(
                                                candidate = activeProximityCandidate,
                                                onAccept = {
                                                    appStore.syncRoomController.acceptProximityCandidate()
                                                    appStore.navigate(AppRoute.SyncRoom)
                                                },
                                                onDismiss = {
                                                    appStore.syncRoomController.dismissProximityCandidate()
                                                },
                                            )
                                        }
                                        val topPendingHostRequest = pendingHostRequests.firstOrNull()
                                        if (splashFinished && !uiState.showOnboarding && topPendingHostRequest != null) {
                                            GuestActionApprovalDialog(
                                                request = topPendingHostRequest,
                                                pendingCount = pendingHostRequests.size,
                                                onApprove = appStore.syncRoomController::approveGuestAction,
                                                onDeny = appStore.syncRoomController::denyGuestAction,
                                            )
                                        }
                                    }
                                    windowControls?.invoke(
                                        !uiState.player.fullscreenOpen && !uiState.showOnboarding,
                                        effectiveDark || (uiState.player.fullscreenOpen && !uiState.showOnboarding),
                                    )
                                }
                            }
                        }
                    }
                }

                val activeStoreState = rootOverlaySlice
                val currentBypass451Enabled = activeStoreState?.bypass451 ?: api.bypass451
                val shouldShowBypass451Dialog = splashFinished &&
                    error451Detected &&
                    !bypass451DialogDismissed &&
                    !currentBypass451Enabled &&
                    activeStoreState?.showOnboarding != true

                if (shouldShowBypass451Dialog) {
                    val dialogStrings = remember(activeStoreState?.lang, initialStrings) {
                        activeStoreState?.lang?.let(::stringsForLang) ?: initialStrings
                    }
                    val dialogDark = when (activeStoreState?.themeMode) {
                        ThemeMode.Dark -> true
                        ThemeMode.Light -> false
                        ThemeMode.System -> systemDark
                        null -> initialDark
                    }
                    val (dialogCustomAccent, dialogAccent) = remember(
                        activeStoreState?.trackColorAccent,
                        activeStoreState?.accentColorHex,
                        activeStoreState?.currentTrackColor,
                        initialCustomAccent,
                        initialAccent,
                    ) {
                        if (activeStoreState != null) {
                            ColorExtractor.resolveEffectiveAccent(
                                trackColorAccent = activeStoreState.trackColorAccent,
                                accentColorHex = activeStoreState.accentColorHex,
                                trackColor = activeStoreState.currentTrackColor,
                            )
                        } else {
                            initialCustomAccent to initialAccent
                        }
                    }
                    val dialogIsNewYearTheme = activeStoreState?.isNewYearThemeActive ?: initialIsNewYearTheme
                    CompositionLocalProvider(
                        LocalStrings provides dialogStrings,
                        LocalWindowControlsHeight provides windowControlsHeight,
                    ) {
                        YaWaveTheme(
                            dark = dialogDark,
                            customAccent = dialogCustomAccent,
                            isNewYearTheme = dialogIsNewYearTheme,
                            accent = dialogAccent,
                            bodyFontFamily = fonts.body,
                            headlineFontFamily = fonts.headline,
                        ) {
                            Bypass451StartupDialog(
                                initialMode = initialSettings.parsedBypass451Mode(),
                                initialCustomUrl = initialSettings.bypass451CustomUrl,
                                onEnable = { mode, customUrl ->
                                    val store = activeAppStore
                                    if (store != null) {
                                        store.applyStartupBypass451(enabled = true, mode = mode, customUrl = customUrl)
                                        store.bootstrap()
                                    } else {
                                        val normalizedCustom = if (mode == Bypass451Mode.Custom) {
                                            YaMusicApi.normalizeApiProxy(customUrl) ?: YaMusicApi.BYPASS_451_PROXY_URL
                                        } else {
                                            null
                                        }
                                        if (mode == Bypass451Mode.Custom) {
                                            api.setApiProxy(normalizedCustom)
                                        } else {
                                            api.setBypass451(true)
                                        }
                                        val latest = settingsStorage.load()
                                        settingsStorage.save(
                                            latest.copy(
                                                bypass451 = true,
                                                bypass451Mode = mode.name,
                                                bypass451CustomUrl = normalizedCustom ?: latest.bypass451CustomUrl,
                                                bypass451PromptShown = true,
                                            ),
                                        )
                                        authController.restoreSession()
                                    }
                                    if (isAndroid) {
                                        AndroidProcessRuntime.clearError451Detected()
                                    }
                                    error451Detected = false
                                    bypass451DialogDismissed = true
                                },
                                onDismiss = {
                                    if (isAndroid) {
                                        AndroidProcessRuntime.clearError451Detected()
                                    }
                                    bypass451DialogDismissed = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

/**
 * Owns [AppStore] creation, bootstrap, and platform bindings independently of [SplashScreenHost]
 * UI gating so app data loads during the splash animation without triggering UI composition.
 */
@Composable
private fun AppStoreLifecycle(
    isAndroid: Boolean,
    api: YaMusicApi,
    audioPlayer: AudioPlayer,
    authController: AuthController,
    settingsStorage: AppSettingsStorage,
    scope: CoroutineScope,
    connectivityMonitor: PlatformConnectivityMonitor?,
    screenLockMonitor: PlatformScreenLockMonitor?,
    reloadNonce: Int,
    onReloadApp: () -> Unit,
    onActiveStoreSet: (AppStore) -> Unit,
    onActiveStoreCleared: (AppStore) -> Unit,
    onStoreChanged: (AppStore?) -> Unit,
) {
    val authState by authController.state.collectAsState()
    val state = authState as? AuthUiState.Authenticated ?: return
    val uid = state.accountStatus.account?.uid
    key(uid, reloadNonce) {
        if (isAndroid) {
            val appStore = remember(uid, reloadNonce) {
                AndroidProcessRuntime.getOrCreateStore(
                    accountStatus = state.accountStatus,
                    reloadNonce = reloadNonce,
                    onReloadApp = onReloadApp,
                    statusVerified = state.statusVerified,
                    onAccountStatusRefreshed = { authController.updateCachedAccountStatus(it) },
                )
            }
            LaunchedEffect(appStore, state.accountStatus, state.statusVerified) {
                appStore.updateAccountStatus(state.accountStatus, verified = state.statusVerified)
            }
            DisposableEffect(appStore) {
                onActiveStoreSet(appStore)
                onDispose {
                    onActiveStoreCleared(appStore)
                }
            }
            LaunchedEffect(appStore) {
                DeepLinkBus.pendingUrl.collect { url ->
                    if (url != null && DeepLinkBus.consume(url) != null) {
                        appStore.openTarget(url)
                    }
                }
            }
        } else {
            var desktopStore by remember(uid, reloadNonce) { mutableStateOf<AppStore?>(null) }
            LaunchedEffect(uid, reloadNonce) {
                val createdStore = withContext(NonCancellable + offlineIoDispatcher) {
                    AppStore(
                        api = api,
                        scope = scope,
                        initialAccount = state.accountStatus,
                        audioPlayer = audioPlayer,
                        settingsStorage = settingsStorage,
                        initialNetworkAvailable = connectivityMonitor?.networkAvailable?.value ?: true,
                        initialScreenLocked = screenLockMonitor?.isCurrentlyScreenLocked() ?: false,
                        isScreenLockedProvider = { screenLockMonitor?.isCurrentlyScreenLocked() ?: false },
                        onReloadApp = onReloadApp,
                        initialStatusVerified = state.statusVerified,
                        onAccountStatusRefreshed = { authController.updateCachedAccountStatus(it) },
                    )
                }
                if (!isActive) {
                    createdStore.release()
                    throw CancellationException("AppStore creation cancelled")
                }
                desktopStore = createdStore
                com.yawave.app.network.OfflineDownloadBridge.bindCancelHandler {
                    createdStore.cancelAllOfflineDownloads()
                }
                com.yawave.app.network.OfflineDownloadBridge.bindResumeHandler {
                    createdStore.resumeManualOfflineDownloads()
                }
                onActiveStoreSet(createdStore)
                onStoreChanged(createdStore)
                createdStore.bootstrap()
            }
            DisposableEffect(desktopStore) {
                val store = desktopStore ?: return@DisposableEffect onDispose {}
                onDispose {
                    com.yawave.app.network.OfflineDownloadBridge.bindCancelHandler(null)
                    com.yawave.app.network.OfflineDownloadBridge.bindResumeHandler(null)
                    onActiveStoreCleared(store)
                    onStoreChanged(null)
                    store.release()
                }
            }
            LaunchedEffect(desktopStore, state.accountStatus, state.statusVerified) {
                desktopStore?.updateAccountStatus(state.accountStatus, verified = state.statusVerified)
            }
            LaunchedEffect(desktopStore, connectivityMonitor) {
                val store = desktopStore ?: return@LaunchedEffect
                connectivityMonitor?.networkAvailable?.collect(store::updateNetworkAvailability)
            }
            LaunchedEffect(desktopStore, screenLockMonitor) {
                val store = desktopStore ?: return@LaunchedEffect
                screenLockMonitor?.isScreenLocked?.collect(store::updateScreenLocked)
            }
            LaunchedEffect(desktopStore) {
                val store = desktopStore ?: return@LaunchedEffect
                DeepLinkBus.pendingUrl.collect { url ->
                    if (url != null && DeepLinkBus.consume(url) != null) {
                        store.openTarget(url)
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderRoute(
    route: AppRoute,
    uiState: AppUiState,
    appStore: AppStore,
    onLogout: () -> Unit,
    narrow: Boolean,
) {
    val strings = LocalStrings.current
    when (route) {
        AppRoute.Wave -> WavePage(uiState, appStore, narrow)
        AppRoute.Search -> SearchPage(uiState, appStore, narrow)
        AppRoute.Trends -> LandingPage("main", strings.navTrends, uiState, appStore, narrow)
        AppRoute.Concerts -> LandingPage("concerts", strings.navConcerts, uiState, appStore, narrow)
        AppRoute.NonMusic -> LandingPage("non_music", strings.navNonMusic, uiState, appStore, narrow)
        AppRoute.Collection -> CollectionPage(uiState, appStore, narrow)
        is AppRoute.CollectionSection -> CollectionSectionPage(uiState, appStore, narrow)
        is AppRoute.ListPage -> ListPage(uiState, appStore, narrow)
        is AppRoute.Artist -> ArtistPage(uiState, appStore, narrow)
        AppRoute.Artists -> MyArtistsPage(uiState, appStore, narrow)
        AppRoute.Settings -> SettingsPage(uiState, appStore, narrow, onLogout)
        is AppRoute.SettingsDetail -> SettingsDetailPage(route.section, uiState, appStore, narrow)
        is AppRoute.Grid -> GridPage(route.title, route.cards, uiState, appStore, narrow)
        AppRoute.Chart -> ChartPage(uiState, appStore, narrow)
        AppRoute.History -> HistoryPage(uiState, appStore, narrow)
        is AppRoute.ArtistFamiliar -> MobileArtistFamiliarScreen(uiState, appStore)
        is AppRoute.Landing -> LandingPage(route.skeletonId, route.title.ifEmpty { strings.navSectionFallback }, uiState, appStore, narrow)
        is AppRoute.Offline -> MobileOfflineScreen(route.section, uiState, appStore, narrow = narrow)
        AppRoute.SyncRoom -> SyncRoomScreen(store = appStore, onBack = appStore::back)
    }
}

internal fun createMediaPlaybackControlHandler(
    store: AppStore,
    onSeekSync: () -> Unit = {},
): MediaPlaybackControlHandler = object : MediaPlaybackControlHandler {
    override fun onPlay() = store.play()
    override fun onPause() = store.pause()
    override fun onTogglePlayPause() = store.togglePlayPause()
    override fun onNext() = store.nextTrack()
    override fun onPrev() = store.prevTrack()
    override fun onSeekTo(positionMs: Long) {
        onSeekSync()
        store.seekToPosition((positionMs.coerceAtLeast(0L)) / 1000f)
    }
    override fun onToggleLike() {
        store.state.value.player.currentTrack?.let(store::toggleLike)
    }
}
