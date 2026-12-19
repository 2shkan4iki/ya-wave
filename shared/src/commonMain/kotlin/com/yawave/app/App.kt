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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.setSingletonImageLoaderFactory
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.MediaPlaybackBridge
import com.yawave.app.audio.MediaPlaybackControlHandler
import com.yawave.app.audio.MediaPlaybackSnapshot
import com.yawave.app.audio.createAudioPlayer
import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.pic
import com.yawave.app.sync.ui.GuestActionApprovalDialog
import com.yawave.app.sync.ui.ProximityJoinSheet
import com.yawave.app.sync.ui.SyncRoomScreen
import com.yawave.app.ui.LoginScreen
import com.yawave.app.ui.assets.AssetStore
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.createYaWaveImageLoader
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.YaSpinner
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
import com.yawave.app.ui.shell.LocalWindowControlsHeight
import com.yawave.app.ui.shell.SplashScreenHost
import com.yawave.app.ui.shell.WINDOW_CONTROLS_HEIGHT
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
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.update.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private fun applyInitialNetworkSettings(
    api: YaMusicApi,
    settingsStorage: AppSettingsStorage,
    settings: PersistedSettings,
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
        if (!latest.bypass451) {
            settingsStorage.save(latest.copy(bypass451 = true))
        }
    }
}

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
    private var onReloadCallback: (() -> Unit)? = null

    fun ensureInitialized(platformName: String) {
        if (initialized) return
        api = YaMusicApi()
        audioPlayer = createAudioPlayer()
        storage = createTokenStorage()
        settingsStorage = createAppSettingsStorage()
        val initialSettings = settingsStorage.load()
        applyInitialNetworkSettings(api, settingsStorage, initialSettings)
        connectivityMonitor = createPlatformConnectivityMonitor()
        screenLockMonitor = createPlatformScreenLockMonitor()
        assetStore = AssetStore(api.client)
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
    }

    fun getOrCreateStore(
        accountStatus: AccountStatusResult,
        reloadNonce: Int,
        onReloadApp: () -> Unit,
    ): AppStore {
        onReloadCallback = onReloadApp
        val key = accountStatus.account?.uid to reloadNonce
        val existing = currentStore
        if (existing != null && currentStoreKey == key) {
            return existing
        }
        mediaBridgeJob?.cancel()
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
        )
        currentStore = store
        currentStoreKey = key

        bindMediaBridge(store)
        com.yawave.app.network.OfflineDownloadBridge.bindCancelHandler {
            store.cancelAllOfflineDownloads()
        }
        scope.launch { store.bootstrap() }
        return store
    }

    private fun bindMediaBridge(store: AppStore) {
        MediaPlaybackBridge.bindControls(
            object : MediaPlaybackControlHandler {
                override fun onPlay() = store.play()
                override fun onPause() = store.pause()
                override fun onTogglePlayPause() = store.togglePlayPause()
                override fun onNext() = store.nextTrack()
                override fun onPrev() = store.prevTrack()
                override fun onSeekTo(positionMs: Long) = store.seekTo(positionMs / 1000f)
                override fun onToggleLike() {
                    store.state.value.player.currentTrack?.let(store::toggleLike)
                }
            },
        )
        mediaBridgeJob = scope.launch {
            store.state
                .map { st ->
                    val track = st.player.currentTrack
                    if (track == null) {
                        null
                    } else {
                        // Bucket position to 5s steps so MediaSession stays in sync without
                        // flooding notification updates on every tick.
                        val coarseSec = (st.player.positionSec.toLong() / 5L) * 5L
                        val coverUrl = track.cover?.takeIf { it.isNotBlank() }?.let { pic(it, 300) }
                        val isLiked = track.id in st.likedTrackIds ||
                            track.id.substringBefore(':') in st.likedTrackIds
                        MediaPlaybackSnapshot(
                            trackId = track.id,
                            title = track.title,
                            artist = track.artists,
                            album = track.albumTitle,
                            coverUrl = coverUrl,
                            durationMs = track.durationMs,
                            positionMs = coarseSec * 1000L,
                            isPlaying = st.player.isPlaying,
                            isLiked = isLiked,
                        )
                    }
                }
                .distinctUntilChanged()
                .collect { snapshot ->
                    MediaPlaybackBridge.updatePlayback(snapshot)
                }
        }
    }

    fun onLogout() {
        mediaBridgeJob?.cancel()
        mediaBridgeJob = null
        MediaPlaybackBridge.bindControls(null)
        MediaPlaybackBridge.stopService()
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
) {
    val platform = remember { getPlatform() }
    val isAndroid = platform.isAndroid
    // Desktop playback and queue advancement must not wait for a hidden window to draw a frame.
    val composeScope = rememberCoroutineScope {
        if (platform.isMobile) kotlin.coroutines.EmptyCoroutineContext else Dispatchers.Main.immediate
    }
    val connectivityMonitor = remember(isAndroid) {
        if (isAndroid) null else createPlatformConnectivityMonitor()
    }
    val screenLockMonitor = remember(isAndroid) {
        if (isAndroid) null else createPlatformScreenLockMonitor()
    }

    if (!isAndroid) {
        DisposableEffect(connectivityMonitor, screenLockMonitor) {
            connectivityMonitor?.start()
            screenLockMonitor?.start()
            onDispose {
                connectivityMonitor?.stop()
                screenLockMonitor?.stop()
            }
        }
    }

    if (isAndroid) {
        remember { AndroidProcessRuntime.ensureInitialized(platform.name); Unit }
    }

    val scope = if (isAndroid) AndroidProcessRuntime.scope else composeScope
    val api = if (isAndroid) AndroidProcessRuntime.api else remember { YaMusicApi() }
    val audioPlayer = if (isAndroid) AndroidProcessRuntime.audioPlayer else remember { createAudioPlayer() }
    val storage = if (isAndroid) AndroidProcessRuntime.storage else remember { createTokenStorage() }
    val settingsStorage = if (isAndroid) AndroidProcessRuntime.settingsStorage else remember { createAppSettingsStorage() }
    val assetStore = if (isAndroid) AndroidProcessRuntime.assetStore else remember(api) { AssetStore(api.client) }
    val sprite by assetStore.sprite.collectAsState()
    val fonts by assetStore.fonts.collectAsState()

    setSingletonImageLoaderFactory { context ->
        createYaWaveImageLoader(context, api.client)
    }

    if (!isAndroid) {
        LaunchedEffect(assetStore) {
            launch { assetStore.loadSprite() }
            launch { assetStore.loadFonts() }
        }
    }

    val authController = if (isAndroid) {
        AndroidProcessRuntime.authController
    } else {
        remember(scope) {
            applyInitialNetworkSettings(api, settingsStorage, settingsStorage.load())
            AuthController(
                api = api,
                storage = storage,
                platformName = platform.name,
                scope = scope,
            )
        }
    }
    val authState by authController.state.collectAsState()

    if (!isAndroid) {
        LaunchedEffect(api, settingsStorage, connectivityMonitor, assetStore) {
            connectivityMonitor?.networkAvailable?.collect { available ->
                if (authController.state.value !is AuthUiState.Authenticated) {
                    api.offlineMode = settingsStorage.load().offlineMode
                }
                if (available && !api.offlineMode) {
                    launch { assetStore.loadSprite() }
                    launch { assetStore.loadFonts() }
                }
            }
        }
    }

    if (!isAndroid) {
        DisposableEffect(api, audioPlayer) {
            onDispose {
                audioPlayer.release()
                api.close()
            }
        }
    }

    val initialSettings = remember(settingsStorage) { settingsStorage.load() }
    val initialStrings = remember(initialSettings) { stringsForLang(initialSettings.lang) }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val initialDark = remember(initialSettings, systemDark) {
        when (initialSettings.parsedThemeMode()) {
            ThemeMode.Dark -> true
            ThemeMode.Light -> false
            ThemeMode.System -> systemDark
        }
    }

    SideEffect {
        applyPlatformTheme(initialSettings.parsedThemeMode())
    }

    SplashScreenHost(
        dark = initialDark,
        smoothMotion = initialSettings.smoothMotion,
    ) {
        CompositionLocalProvider(
            LocalSpriteSheet provides sprite,
            LocalStrings provides initialStrings,
            LocalWindowControlsHeight provides if (windowControls == null) 0.dp else WINDOW_CONTROLS_HEIGHT,
        ) {
            when (val state = authState) {
                AuthUiState.CheckingSession -> {
                    YaWaveTheme(
                        dark = initialDark,
                        customAccent = initialSettings.customAccent,
                        bodyFontFamily = fonts.body,
                        headlineFontFamily = fonts.headline,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledBasic),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaSpinner(color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled)
                        }
                        windowControls?.invoke(false, initialDark)
                    }
                }

                is AuthUiState.LoggedOut -> {
                    YaWaveTheme(
                        dark = initialDark,
                        customAccent = initialSettings.customAccent,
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
                    var reloadNonce by remember { mutableIntStateOf(0) }
                    val handleLogout: () -> Unit = if (isAndroid) {
                        AndroidProcessRuntime::onLogout
                    } else {
                        authController::logout
                    }

                    key(state.accountStatus.account?.uid, reloadNonce) {
                    val appStore = if (isAndroid) {
                        remember(state.accountStatus.account?.uid, reloadNonce) {
                            AndroidProcessRuntime.getOrCreateStore(
                                accountStatus = state.accountStatus,
                                reloadNonce = reloadNonce,
                                onReloadApp = { reloadNonce++ },
                            )
                        }
                    } else {
                        remember(state.accountStatus.account?.uid, reloadNonce) {
                            AppStore(
                                api = api,
                                scope = scope,
                                initialAccount = state.accountStatus,
                                audioPlayer = audioPlayer,
                                settingsStorage = settingsStorage,
                                initialNetworkAvailable = connectivityMonitor?.networkAvailable?.value ?: true,
                                initialScreenLocked = screenLockMonitor?.isCurrentlyScreenLocked() ?: false,
                                isScreenLockedProvider = { screenLockMonitor?.isCurrentlyScreenLocked() ?: false },
                                onReloadApp = { reloadNonce++ },
                            )
                        }
                    }
                    if (!isAndroid) {
                        DisposableEffect(appStore) {
                            onStoreChanged(appStore)
                            onDispose {
                                onStoreChanged(null)
                                appStore.release()
                            }
                        }
                        LaunchedEffect(appStore, connectivityMonitor) {
                            connectivityMonitor?.networkAvailable?.collect(appStore::updateNetworkAvailability)
                        }
                        LaunchedEffect(appStore, screenLockMonitor) {
                            screenLockMonitor?.isScreenLocked?.collect(appStore::updateScreenLocked)
                        }
                        LaunchedEffect(appStore) {
                            appStore.bootstrap()
                        }
                    }
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(appStore, lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_RESUME -> {
                                    appStore.refreshOfflineDownloads()
                                    com.yawave.app.offline.refreshOfflineReserveBackgroundWork()
                                    appStore.syncRoomController.setAppForeground(true)
                                }
                                Lifecycle.Event.ON_PAUSE -> {
                                    appStore.syncRoomController.setAppForeground(false)
                                }
                                else -> Unit
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                            appStore.syncRoomController.setAppForeground(false)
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
                    val pendingDeepLink by DeepLinkBus.pendingUrl.collectAsState()
                    LaunchedEffect(appStore, pendingDeepLink) {
                        val url = pendingDeepLink ?: return@LaunchedEffect
                        if (DeepLinkBus.consume(url) != null) {
                            appStore.openTarget(url)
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
                    SideEffect {
                        applyPlatformTheme(uiState.themeMode)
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

                    CompositionLocalProvider(
                        LocalStrings provides strings,
                        LocalSloplessAiTrackIds provides if (uiState.sloplessEnabled) uiState.sloplessAiTrackIds else emptySet(),
                    ) {
                    YaWaveTheme(
                        dark = effectiveDark,
                        customAccent = effectiveCustomAccent,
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
                                        skipAnimation = uiState.skipNextRouteAnimation,
                                    ) { route ->
                                        RenderRoute(
                                            route = route,
                                            uiState = uiState,
                                            appStore = appStore,
                                            onLogout = handleLogout,
                                            narrow = narrow,
                                        )
                                    }
                                },
                                previousPageContent = uiState.previousRoute?.let { prev ->
                                    {
                                        RenderRoute(
                                            route = prev,
                                            uiState = uiState.stateForRoute(prev),
                                            appStore = appStore,
                                            onLogout = handleLogout,
                                            narrow = true,
                                        )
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
                            if (uiState.offlineRoomEnabled && !uiState.showOnboarding && activeProximityCandidate != null) {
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
                            if (!uiState.showOnboarding && topPendingHostRequest != null) {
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
