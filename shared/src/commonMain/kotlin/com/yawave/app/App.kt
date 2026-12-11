package com.yawave.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.YaSpinner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import coil3.compose.setSingletonImageLoaderFactory
import com.yawave.app.audio.createAudioPlayer
import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.LoginScreen
import com.yawave.app.ui.assets.AssetStore
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.createYaWaveImageLoader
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
import com.yawave.app.ui.screens.MobileProfileScreen
import com.yawave.app.ui.screens.ModalOverlay
import com.yawave.app.ui.screens.MyArtistsPage
import com.yawave.app.ui.screens.SearchPage
import com.yawave.app.ui.screens.SettingsDetailPage
import com.yawave.app.ui.screens.SettingsPage
import com.yawave.app.ui.screens.WavePage
import com.yawave.app.ui.shell.AppShell
import com.yawave.app.ui.shell.SplashScreenHost
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.NavDirection
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@Composable
@Preview
fun App() {
    val platformName = remember { getPlatform().name }
    val scope = rememberCoroutineScope()
    val api = remember { YaMusicApi() }
    val audioPlayer = remember { createAudioPlayer() }
    val storage = remember { createTokenStorage() }
    val settingsStorage = remember { createAppSettingsStorage() }
    val assetStore = remember(api) { AssetStore(api.client) }
    val sprite by assetStore.sprite.collectAsState()
    val fonts by assetStore.fonts.collectAsState()

    setSingletonImageLoaderFactory { context ->
        createYaWaveImageLoader(context, api.client)
    }

    LaunchedEffect(assetStore) {
        launch { assetStore.loadSprite() }
        launch { assetStore.loadFonts() }
    }

    val authController = remember(scope) {
        AuthController(
            api = api,
            storage = storage,
            platformName = platformName,
            scope = scope,
        )
    }
    val authState by authController.state.collectAsState()

    DisposableEffect(api, audioPlayer) {
        onDispose {
            audioPlayer.release()
            api.close()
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

    SplashScreenHost(
        dark = initialDark,
        smoothMotion = initialSettings.smoothMotion,
    ) {
        CompositionLocalProvider(
            LocalSpriteSheet provides sprite,
            LocalStrings provides initialStrings,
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
                    }
                }

                is AuthUiState.Authenticated -> {
                    var reloadNonce by remember { mutableIntStateOf(0) }

                    key(state.accountStatus.account?.uid, reloadNonce) {
                    val appStore = remember(state.accountStatus.account?.uid, reloadNonce) {
                        AppStore(
                            api = api,
                            scope = scope,
                            initialAccount = state.accountStatus,
                            audioPlayer = audioPlayer,
                            settingsStorage = settingsStorage,
                            onReloadApp = { reloadNonce++ },
                        )
                    }
                    DisposableEffect(appStore) {
                        onDispose { appStore.release() }
                    }
                    LaunchedEffect(appStore) {
                        appStore.bootstrap()
                    }
                    val uiState by appStore.state.collectAsState()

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
                        AppShell(
                            state = uiState,
                            store = appStore,
                            onLogout = authController::logout,
                            pageContent = { narrow ->
                                AnimatedContent(
                                    targetState = uiState.route,
                                    transitionSpec = {
                                        if (uiState.skipNextRouteAnimation) {
                                            EnterTransition.None togetherWith ExitTransition.None
                                        } else {
                                            when (uiState.navDirection) {
                                                NavDirection.Back ->
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 10 })
                                                        .togetherWith(
                                                            fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                                                slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { it / 14 },
                                                        )
                                                NavDirection.Forward ->
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 })
                                                        .togetherWith(
                                                            fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                                                slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -it / 14 },
                                                        )
                                                NavDirection.Tab ->
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { 12 })
                                                        .togetherWith(fadeOut(tween(110, easing = FastOutSlowInEasing)))
                                            }
                                        }
                                    },
                                    label = "routeTransition",
                                ) { route ->
                                    RenderRoute(
                                        route = route,
                                        uiState = uiState,
                                        appStore = appStore,
                                        authController = authController,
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
                                        authController = authController,
                                        narrow = true,
                                    )
                                }
                            },
                            modalOverlay = { modal, logout ->
                                ModalOverlay(modal = modal, state = uiState, store = appStore, onLogout = logout)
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

@Composable
private fun RenderRoute(
    route: AppRoute,
    uiState: AppUiState,
    appStore: AppStore,
    authController: AuthController,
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
        AppRoute.Settings -> SettingsPage(uiState, appStore, narrow, authController::logout)
        is AppRoute.SettingsDetail -> SettingsDetailPage(route.section, uiState, appStore, narrow)
        is AppRoute.Grid -> GridPage(route.title, route.cards, uiState, appStore, narrow)
        AppRoute.Chart -> ChartPage(uiState, appStore, narrow)
        AppRoute.History -> HistoryPage(uiState, appStore, narrow)
        AppRoute.Profile -> MobileProfileScreen(uiState, appStore, onLogout = authController::logout)
        is AppRoute.ArtistFamiliar -> MobileArtistFamiliarScreen(uiState, appStore)
        is AppRoute.Landing -> LandingPage(route.skeletonId, route.title.ifEmpty { strings.navSectionFallback }, uiState, appStore, narrow)
    }
}
