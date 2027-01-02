package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.yawave.app.ui.shell.v2.FullscreenPlayerV2
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.player.LocalProgressiveBlurDisabled
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.localArtistCoverUri
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AppUpdateBannerOverlay
import com.yawave.app.ui.components.LocalArtistCoverLoader
import com.yawave.app.ui.components.LocalTextInputFocusTracker
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.LocalTrackMenuState
import com.yawave.app.ui.components.TextInputFocusTracker
import com.yawave.app.ui.components.TrackMenuCallbacks
import com.yawave.app.ui.components.TrackMenuDynamicState
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.screens.MobileTrailerSheet
import com.yawave.app.ui.state.AccountProtectionBannerState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.HotkeyKeyCatalog
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.state.SystemMediaAction
import com.yawave.app.ui.state.WavePlaybackMode
import com.yawave.app.ui.state.findHotkeyActionForKey
import com.yawave.app.ui.state.findSystemMediaActionForKey
import com.yawave.app.ui.state.isSettingsDestination
import com.yawave.app.ui.theme.RgbColor
import com.yawave.app.ui.theme.WavePalette
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class MouseNavDirection { Back, Forward }

internal class MouseNavDebounce(
    private val minIntervalMs: Long = 100L,
) {
    private var lastMark = TimeSource.Monotonic.markNow() - 1000.milliseconds

    fun tryAcquire(): Boolean {
        if (lastMark.elapsedNow() < minIntervalMs.milliseconds) return false
        lastMark = TimeSource.Monotonic.markNow()
        return true
    }
}

internal val WINDOW_CONTROLS_HEIGHT = 32.dp
internal val DESKTOP_LAYOUT_MIN_WIDTH = 680.dp
internal val DESKTOP_NAVBAR_WIDTH = 204.dp
internal val LocalWindowControlsHeight = staticCompositionLocalOf { 0.dp }

internal fun desktopContentFrameTopPadding(windowTop: Dp): Dp = maxOf(8.dp, windowTop)

internal fun isMobileSwipeBackEnabled(
    route: AppRoute,
    noOverlayOpen: Boolean,
): Boolean = noOverlayOpen && !isMobileTopLevelRoute(route)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun AppShell(
    state: AppUiState,
    store: AppStore,
    onLogout: () -> Unit,
    pageContent: @Composable (narrow: Boolean) -> Unit,
    modalOverlay: @Composable (ActiveModal, () -> Unit) -> Unit = { _, _ -> },
    previousPageContent: (@Composable () -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val isDark = YaWaveTheme.isDark
    val isWave = state.route is AppRoute.Wave
    val waveRgb = state.activeWaveColor?.let { RgbColor(it.r, it.g, it.b) }
    val waveStops = if (state.isNewYearThemeActive) {
        if (isDark) WinterPalette.DarkWaveStops else WinterPalette.LightWaveStops
    } else {
        WavePalette.waveStopsForColor(waveRgb)
    }
    val transitionStartFraction = rememberTransitionStartFraction(state)
    val rootFocusRequester = remember { FocusRequester() }
    val textInputFocusTracker = remember { TextInputFocusTracker() }
    val mouseNavDebounce = remember { MouseNavDebounce() }

    val handleMouseNav: (MouseNavDirection) -> Unit = { direction ->
        if (mouseNavDebounce.tryAcquire()) {
            val cur = store.state.value
            when (direction) {
                MouseNavDirection.Back -> {
                    when {
                        cur.activeModal != null -> store.closeModal()
                        cur.trailerSheet.open -> store.closeTrailerSheet()
                        cur.player.fullscreenOpen -> store.setFullscreen(false)
                        cur.trackInfoPanel != null -> store.closeTrackInfoPanel()
                        cur.canBack -> store.back()
                    }
                }
                MouseNavDirection.Forward -> {
                    if (cur.activeModal == null && !cur.trailerSheet.open && !cur.player.fullscreenOpen && cur.canForward) {
                        store.forward()
                    }
                }
            }
        }
    }

    PlatformMouseNavigationEffect(
        onBack = { handleMouseNav(MouseNavDirection.Back) },
        onForward = { handleMouseNav(MouseNavDirection.Forward) },
    )

    val systemMediaDeduplicator = remember { SystemMediaActionDeduplicator() }

    val handleSystemMediaAction: (SystemMediaAction, SystemMediaSource) -> Unit = { action, source ->
        if (systemMediaDeduplicator.shouldHandle(action, source)) {
            when (action) {
                SystemMediaAction.PlayPause -> store.togglePlayPause()
                SystemMediaAction.Play -> store.play()
                SystemMediaAction.Pause, SystemMediaAction.Stop -> store.pause()
                SystemMediaAction.NextTrack -> store.nextTrack()
                SystemMediaAction.PrevTrack -> store.prevTrack()
            }
        }
    }

    PlatformMediaControlsEffect(
        metadata = buildPlatformMediaMetadata(
            player = state.player,
            isLiked = state.player.currentTrack?.id in state.likedTrackIds,
        ),
        onAction = handleSystemMediaAction,
        onSeekToSec = store::seekToPosition,
        onToggleLike = { store.state.value.player.currentTrack?.let(store::toggleLike) },
        onSetShuffle = store::setShuffle,
        onSetRepeatMode = store::setRepeatMode,
        stateFlow = store.state,
        timelineFlow = store.mediaTimeline,
        api = store.api,
    )

    LaunchedEffect(state.activeModal, state.capturingHotkey) {
        if (state.activeModal == null || state.activeModal == ActiveModal.Shortcuts || state.capturingHotkey != null) {
            try {
                rootFocusRequester.requestFocus()
            } catch (_: IllegalStateException) {
                // Focus target may not be attached yet in headless tests
            }
        }
    }

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val ownPlaylists = remember(state.userPlaylists, state.collection.data, state.uid) {
        (state.userPlaylists + state.collection.data?.playlistTabs.orEmpty().flatMap { it.second })
            .filter { it.uid == state.uid && it.kind != "3" }
            .distinctBy { it.kind }
    }

    val platformShare = rememberPlatformShare()
    val useSystemShare = com.yawave.app.getPlatform().isMobile
    val shareTrackAction: (Track) -> Unit = remember(
        store,
        platformShare,
        useSystemShare,
        state.offlineRoomEnabled,
        strings.linkCopied,
        clipboard,
    ) {
        { track ->
            if (useSystemShare && state.offlineRoomEnabled) {
                store.openModal(ActiveModal.TrackShareMenu(track))
            } else {
                shareOrCopyLink(
                    url = com.yawave.app.network.ApiLinks.trackLink(track),
                    title = track.title,
                    useSystemShare = useSystemShare,
                    platformShare = platformShare,
                    copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                    showCopiedToast = { store.showToast(strings.linkCopied) },
                )
            }
        }
    }
    val nextTrackMenuDynamicState = TrackMenuDynamicState(
        likedTrackIds = state.likedTrackIds,
        dislikedTrackIds = state.dislikedTrackIds,
        downloadedTrackIds = state.downloadedTrackIds,
        downloadingTrackIds = state.downloadingTrackIds,
        currentTrackId = state.player.currentTrack?.id,
        ownPlaylists = ownPlaylists,
    )
    val trackMenuDynamicStateHolder = remember { mutableStateOf(nextTrackMenuDynamicState) }
    SideEffect {
        if (trackMenuDynamicStateHolder.value != nextTrackMenuDynamicState) {
            trackMenuDynamicStateHolder.value = nextTrackMenuDynamicState
        }
    }
    val trackMenuCallbacks = remember(
        store,
        platformShare,
        useSystemShare,
        shareTrackAction,
        clipboard,
        strings.linkCopied,
        strings.htmlCodeCopied,
        trackMenuDynamicStateHolder,
    ) {
        TrackMenuCallbacks(
            onToggleLike = store::toggleLike,
            onToggleDislike = store::toggleDislike,
            onStartTrackWave = store::startTrackWave,
            onPlayNext = store::playNextInQueue,
            onAppendToQueue = store::appendToQueue,
            onOpenQueue = { store.toggleSidePanel(PlayerSidePanel.Queue) },
            onOpenLyrics = { store.toggleSidePanel(PlayerSidePanel.Lyrics) },
            onAddToPlaylist = store::addTrackToPlaylist,
            onCreatePlaylist = { store.openModal(ActiveModal.CreatePlaylist) },
            onCopyLink = { link ->
                shareOrCopyLink(
                    url = link,
                    useSystemShare = useSystemShare,
                    platformShare = platformShare,
                    copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                    showCopiedToast = { store.showToast(strings.linkCopied) },
                )
            },
            onCopyHtml = { html ->
                clipboard.setText(AnnotatedString(html))
                store.showToast(strings.htmlCodeCopied)
            },
            onShareTrack = shareTrackAction,
            onOpenAlbum = { target, title -> store.openTarget(target, title) },
            onOpenArtist = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
            onOpenTrackAbout = { track -> store.openTrackInfoPanel(track) },
            onDownloadTrack = { track -> store.downloadTrack(track) },
            onRemoveDownloadedTrack = { track -> store.removeDownloadedTrack(track.id) },
            onReplaceTrackAudio = { track -> store.replaceTrackAudio(track) },
            onRemoveLocalAudio = { track -> store.removeLocalTrackAudio(track) },
            onTrackTitleClick = { track -> store.onTrackTitleClick(track) },
            dynamicState = trackMenuDynamicStateHolder,
        )
    }

    val waveBaseBg = if (state.isNewYearThemeActive) {
        if (isDark) WinterPalette.DarkBaseBg else WinterPalette.LightBaseBg
    } else {
        colors.backgroundColorPrimaryEnabledBasic
    }
    val artistCoverLoader: suspend (String) -> String? = remember(store) {
        { artistId ->
            OfflineMusicStore.localArtistCoverUri(artistId)
                ?: store.cachedArtistBrief(artistId)?.cover?.takeIf { it.isNotBlank() }
                ?: store.fetchArtistBrief(artistId)?.cover?.takeIf { it.isNotBlank() }
        }
    }
    CompositionLocalProvider(
        LocalTextInputFocusTracker provides textInputFocusTracker,
        LocalTrackMenuCallbacks provides trackMenuCallbacks,
        LocalTrackMenuState provides trackMenuDynamicStateHolder,
        LocalArtistCoverLoader provides artistCoverLoader,
        LocalProgressiveBlurDisabled provides state.devDisableProgressiveBlur,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isWave) {
                        Modifier.background(waveBaseBg)
                    } else if (state.isNewYearThemeActive) {
                        Modifier.background(WinterPalette.backdropBrush(isDark, isWave = false))
                    } else {
                        Modifier.background(colors.backgroundColorPrimaryEnabledBasic)
                    },
                )
                .focusRequester(rootFocusRequester)
                .focusable()
                .pointerInput(store) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) {
                                val navDir = event.platformMouseNavDirection()
                                if (navDir != null) {
                                    handleMouseNav(navDir)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    val systemMediaAction = findSystemMediaActionForKey(event.key)
                    if (systemMediaAction != null) {
                        if (event.type == KeyEventType.KeyDown) {
                            handleSystemMediaAction(systemMediaAction, SystemMediaSource.ComposeKey)
                        }
                        return@onPreviewKeyEvent true
                    }
                    val capturing = state.capturingHotkey
                    if (state.activeModal == ActiveModal.Shortcuts && capturing != null) {
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                        if (event.key == Key.Escape) {
                            store.cancelHotkeyCapture()
                            return@onPreviewKeyEvent true
                        }
                        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed) {
                            return@onPreviewKeyEvent true
                        }
                        val keyName = HotkeyKeyCatalog.nameForKey(event.key)
                        if (keyName != null) {
                            store.assignHotkey(capturing.first, capturing.second, keyName)
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        when {
                            state.activeModal != null -> {
                                store.closeModal()
                                true
                            }
                            state.trailerSheet.open -> {
                                store.closeTrailerSheet()
                                true
                            }
                            state.player.fullscreenOpen -> {
                                store.setFullscreen(false)
                                true
                            }
                            state.trackInfoPanel != null -> {
                                store.closeTrackInfoPanel()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    if (state.activeModal == ActiveModal.Shortcuts) return@onKeyEvent false
                    if (textInputFocusTracker.isFocused) return@onKeyEvent false
                    if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed) return@onKeyEvent false
                    when (findHotkeyActionForKey(state.hotkeys, event.key)) {
                        HotkeyAction.TogglePlay -> {
                            store.togglePlayPause()
                            true
                        }
                        HotkeyAction.NextTrack -> {
                            store.nextTrack()
                            true
                        }
                        HotkeyAction.PrevTrack -> {
                            store.prevTrack()
                            true
                        }
                        HotkeyAction.ToggleLike -> {
                            state.player.currentTrack?.let(store::toggleLike)
                            true
                        }
                        HotkeyAction.ToggleMute -> {
                            store.toggleMute()
                            true
                        }
                        HotkeyAction.ToggleShuffle -> {
                            store.toggleShuffle()
                            true
                        }
                        HotkeyAction.CycleRepeat -> {
                            store.cycleRepeat()
                            true
                        }
                        HotkeyAction.SeekBackward -> {
                            store.seekBy(-5f)
                            true
                        }
                        HotkeyAction.SeekForward -> {
                            store.seekBy(5f)
                            true
                        }
                        HotkeyAction.VolumeUp -> {
                            store.setVolume(state.player.volume + 0.05f)
                            true
                        }
                        HotkeyAction.VolumeDown -> {
                            store.setVolume(state.player.volume - 0.05f)
                            true
                        }
                        HotkeyAction.ToggleFullscreen -> {
                            if (state.player.currentTrack != null) {
                                store.setFullscreen(!state.player.fullscreenOpen)
                            }
                            true
                        }
                        null -> false
                    }
                },
    ) {
        val shellWidth = maxWidth
        val narrow = shellWidth < DESKTOP_LAYOUT_MIN_WIDTH
        val windowTop = LocalWindowControlsHeight.current

        CompositionLocalProvider(LocalIsMobileLayout provides narrow) {
        if (narrow) {
            val mobileTopBarController = remember { MobileTopBarController(initialRoute = state.route) }
            mobileTopBarController.syncRoute(state.route)
            val prevRoute = state.previousRoute
            val prevTopBarController = if (prevRoute != null) {
                remember(prevRoute) {
                    MobileTopBarController(initialRoute = prevRoute).apply {
                        seedFromRoute(mobileTopBarController, prevRoute)
                    }
                }
            } else {
                null
            }
            val safePadding = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
            val showBottomBar = !state.route.isSettingsDestination()
            val showMiniPlayer = showBottomBar && state.route !is AppRoute.Wave
            val prevShowBottomBar = prevRoute != null && !prevRoute.isSettingsDestination()
            val prevShowMiniPlayer = prevShowBottomBar && prevRoute !is AppRoute.Wave
            val topOverlayPadding = MOBILE_TOP_BAR_HEIGHT + safePadding.calculateTopPadding() + windowTop
            val bottomOverlayPadding = (if (showBottomBar) 60.dp else 0.dp) +
                (if (showMiniPlayer) 74.dp else 0.dp) + safePadding.calculateBottomPadding()
            val prevBottomOverlayPadding = (if (prevShowBottomBar) 60.dp else 0.dp) +
                (if (prevShowMiniPlayer) 74.dp else 0.dp) + safePadding.calculateBottomPadding()
            val canHandleMobileBack = state.activeModal != null ||
                state.trailerSheet.open ||
                state.player.fullscreenOpen ||
                state.trackInfoPanel != null ||
                state.canBack ||
                !isMobileTopLevelRoute(state.route)
            val handleMobileBack: () -> Unit = {
                val cur = store.state.value
                when {
                    cur.activeModal != null -> store.closeModal()
                    cur.trailerSheet.open -> store.closeTrailerSheet()
                    cur.player.fullscreenOpen -> store.setFullscreen(false)
                    cur.trackInfoPanel != null -> store.closeTrackInfoPanel()
                    cur.canBack -> store.back()
                    !isMobileTopLevelRoute(cur.route) -> store.navigate(AppRoute.Wave)
                }
            }

            val handleSwipeBack: () -> Unit = {
                val cur = store.state.value
                if (cur.canBack && cur.activeModal == null && !cur.trailerSheet.open && !cur.player.fullscreenOpen && cur.trackInfoPanel == null) {
                    if (prevTopBarController != null && prevTopBarController.currentRoute == cur.previousRoute) {
                        mobileTopBarController.seedFrom(prevTopBarController)
                    }
                    store.backInstant()
                } else {
                    handleMobileBack()
                }
            }

            PlatformBackHandler(
                enabled = canHandleMobileBack,
                onBack = handleMobileBack,
            )

            CompositionLocalProvider(
                LocalMobileTopOverlayPadding provides topOverlayPadding,
                LocalMobileBottomOverlayPadding provides bottomOverlayPadding,
                LocalMobileTopBarController provides mobileTopBarController,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val noOverlayOpen = state.activeModal == null &&
                        !state.trailerSheet.open &&
                        !state.player.fullscreenOpen &&
                        state.trackInfoPanel == null
                    val swipeBackEnabled = isMobileSwipeBackEnabled(state.route, noOverlayOpen)
                    MobileSwipeBackContainer(
                        enabled = swipeBackEnabled,
                        onBack = handleSwipeBack,
                        routeKey = state.route,
                        previousContent = if (swipeBackEnabled && state.canBack && prevRoute != null && prevTopBarController != null && previousPageContent != null) {
                            {
                                val prevIsWave = prevRoute is AppRoute.Wave
                                val prevRouteState = remember(prevRoute, state) { state.stateForRoute(prevRoute) }
                                CompositionLocalProvider(
                                    LocalMobileTopBarController provides prevTopBarController,
                                    LocalMobileBottomOverlayPadding provides prevBottomOverlayPadding,
                                    LocalRouteScrollScopeId provides (state.previousRouteEntryId ?: 0L),
                                    LocalRouteScrollReadOnly provides true,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(
                                                if (prevIsWave && (isDark || state.isNewYearThemeActive)) {
                                                    Modifier.background(Brush.verticalGradient(waveStops))
                                                } else if (prevIsWave) {
                                                    Modifier.background(waveBaseBg)
                                                } else {
                                                    Modifier
                                                        .background(colors.backgroundColorPrimaryEnabledContent)
                                                        .then(
                                                            if (state.isNewYearThemeActive) {
                                                                Modifier.background(WinterPalette.ambientFrostGlowBrush(isDark))
                                                            } else {
                                                                Modifier
                                                            },
                                                        )
                                                },
                                            ),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .progressiveEdgeBlur(
                                                    topHeight = topOverlayPadding + 24.dp,
                                                    bottomHeight = if (prevShowMiniPlayer) prevBottomOverlayPadding + 26.dp else 60.dp + safePadding.calculateBottomPadding() + 34.dp,
                                                    topMaxRadius = 22.dp,
                                                    bottomMaxRadius = 22.dp,
                                                    enabled = !state.effectiveLightMode,
                                                    topStrengthProvider = {
                                                        if (prevIsWave || (prevTopBarController.transparentBackground && !prevTopBarController.searchExpanded)) 0f else 1f
                                                    },
                                                    bottomStrengthProvider = {
                                                        if (prevShowBottomBar && !prevIsWave) 1f else 0f
                                                    },
                                                ),
                                        ) {
                                            previousPageContent()
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .fillMaxWidth()
                                                .padding(top = windowTop),
                                        ) {
                                            MobileTopBar(
                                                state = prevRouteState,
                                                route = prevRoute,
                                                controller = prevTopBarController,
                                                onBack = {},
                                                onOpenSearch = {},
                                                onOpenProfile = {},
                                                interactive = false,
                                                animateBackground = false,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        underlayOverlay = if (!showBottomBar && prevShowBottomBar && prevTopBarController != null) {
                            {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth(),
                                ) {
                                    if (prevShowMiniPlayer) {
                                        MiniPlayer(
                                            player = state.player,
                                            isLiked = state.player.currentTrack?.id in state.likedTrackIds,
                                            onTogglePlay = {},
                                            onToggleLike = {},
                                            onOpenFullscreen = {},
                                            onPrev = {},
                                            onNext = {},
                                            onSeek = {},
                                            transitionStartFraction = transitionStartFraction,
                                            activeMixVisual = state.activeMixVisual,
                                            mixTransitionAnimation = state.mixTransitionAnimation && !state.effectiveLightMode,
                                            positionSecFlow = store.playbackPositionSec,
                                            isAnimationActive = false,
                                        )
                                    }
                                    MobileNavbar(
                                        currentRoute = prevRoute,
                                        hideNavTrends = state.hideNavTrends,
                                        hideNavConcerts = state.hideNavConcerts,
                                        hideNavNonMusic = state.hideNavNonMusic,
                                        lightIconsOnTransparent = prevTopBarController.lightIconsOnTransparent,
                                        animateBackground = false,
                                        onSelectRoute = {},
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val targetTopBarBgFactor = if (isWave || (mobileTopBarController.transparentBackground && !mobileTopBarController.searchExpanded)) 0f else 1f
                        val targetBottomBarBlurFactor = if (showBottomBar && !isWave) 1f else 0f
                        val routeBlurSnapTracker = remember {
                            object {
                                var lastEntryId: Long = state.routeEntryId
                                var lastIsWave: Boolean = isWave
                                var snapEpoch: Int = 0
                            }
                        }
                        if (state.routeEntryId != routeBlurSnapTracker.lastEntryId) {
                            if (state.skipNextRouteAnimation || routeBlurSnapTracker.lastIsWave != isWave) {
                                routeBlurSnapTracker.snapEpoch++
                            }
                            routeBlurSnapTracker.lastEntryId = state.routeEntryId
                            routeBlurSnapTracker.lastIsWave = isWave
                        }
                        val blurSnapEpoch = routeBlurSnapTracker.snapEpoch
                        val topBarBgFactorState = key(blurSnapEpoch) {
                            animateFloatAsState(
                                targetValue = targetTopBarBgFactor,
                                animationSpec = tween(durationMillis = 180),
                                label = "mobileTopBarBlurFactor",
                            )
                        }
                        val bottomBarBlurFactorState = key(blurSnapEpoch) {
                            animateFloatAsState(
                                targetValue = targetBottomBarBlurFactor,
                                animationSpec = tween(durationMillis = 180),
                                label = "mobileBottomBarBlurFactor",
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (isWave && (isDark || state.isNewYearThemeActive)) {
                                        Modifier.background(Brush.verticalGradient(waveStops))
                                    } else if (isWave) {
                                        Modifier.background(waveBaseBg)
                                    } else {
                                        Modifier
                                            .background(colors.backgroundColorPrimaryEnabledContent)
                                            .then(
                                                if (state.isNewYearThemeActive) {
                                                    Modifier.background(WinterPalette.ambientFrostGlowBrush(isDark))
                                                } else {
                                                    Modifier
                                                },
                                            )
                                    },
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .progressiveEdgeBlur(
                                        topHeight = topOverlayPadding + 24.dp,
                                        bottomHeight = if (showMiniPlayer) bottomOverlayPadding + 26.dp else 60.dp + safePadding.calculateBottomPadding() + 34.dp,
                                        topMaxRadius = 22.dp,
                                        bottomMaxRadius = 22.dp,
                                        enabled = !state.effectiveLightMode,
                                        topStrengthProvider = { topBarBgFactorState.value },
                                        bottomStrengthProvider = { bottomBarBlurFactorState.value },
                                    ),
                            ) {
                                CompositionLocalProvider(LocalRouteScrollScopeId provides state.routeEntryId) {
                                    pageContent(true)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .padding(top = windowTop),
                            ) {
                                MobileTopBar(
                                    state = state,
                                    controller = mobileTopBarController,
                                    onBack = handleMobileBack,
                                    onOpenSearch = { store.navigate(AppRoute.Search) },
                                    onOpenProfile = { store.navigate(AppRoute.Settings) },
                                    interactive = !state.player.fullscreenOpen,
                                )
                            }
                        }
                    }

                    if (showBottomBar) Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                    ) {
                        if (showMiniPlayer) {
                            MiniPlayer(
                                player = state.player,
                                isLiked = state.player.currentTrack?.id in state.likedTrackIds,
                                onTogglePlay = store::togglePlayPause,
                                onToggleLike = { state.player.currentTrack?.let(store::toggleLike) },
                                onOpenFullscreen = { store.setFullscreen(true) },
                                onPrev = store::prevTrack,
                                onNext = store::nextTrack,
                                onSeek = store::seekTo,
                                transitionStartFraction = transitionStartFraction,
                                activeMixVisual = state.activeMixVisual,
                                mixTransitionAnimation = state.mixTransitionAnimation && !state.effectiveLightMode,
                                positionSecFlow = store.playbackPositionSec,
                                isAnimationActive = !state.player.fullscreenOpen,
                                cloudSync = state.cloudSync,
                                onTakeOverHere = store.cloudSyncController::takeOverPlaybackHere,
                                onTransferTo = store.cloudSyncController::transferPlaybackTo,
                                onDeviceVolumeChange = store.cloudSyncController::setDeviceVolume,
                                onTogglePrivateGroup = store::setCloudSyncPrivateGroup,
                                onReconnectSync = store.cloudSyncController::reconnectNow,
                                onOpenSyncSettings = {
                                    store.navigate(AppRoute.SettingsDetail(SettingsSection.GeneralPlayback))
                                },
                                onToggleSimultaneousPlayback = store.cloudSyncController::setSimultaneousPlayback,
                            )
                        }
                        val navbarSnapTracker = remember {
                            object {
                                var lastEntryId: Long = state.routeEntryId
                                var snapEpoch: Int = 0
                            }
                        }
                        if (state.routeEntryId != navbarSnapTracker.lastEntryId) {
                            if (state.skipNextRouteAnimation) {
                                navbarSnapTracker.snapEpoch++
                            }
                            navbarSnapTracker.lastEntryId = state.routeEntryId
                        }
                        MobileNavbar(
                            currentRoute = state.route,
                            hideNavTrends = state.hideNavTrends,
                            hideNavConcerts = state.hideNavConcerts,
                            hideNavNonMusic = state.hideNavNonMusic,
                            lightIconsOnTransparent = mobileTopBarController.lightIconsOnTransparent,
                            snapKey = navbarSnapTracker.snapEpoch,
                            onSelectRoute = store::navigate,
                            onOpenDevTools = { store.navigate(AppRoute.SettingsDetail(SettingsSection.DevTools)) },
                        )
                    }
                }
            }
        } else {
            val typo = YaWaveTheme.typography
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                val renderNavbar: @Composable () -> Unit = {
                    DesktopNavbar(
                        currentRoute = state.route,
                        collapsed = state.sidebarCollapsed,
                        pins = state.pins,
                        accountName = state.accountName,
                        accountLogin = state.accountLogin,
                        avatarUrl = state.avatarUrl,
                        hasPlus = state.hasPlus,
                        darkTheme = state.darkTheme,
                        themeMode = state.themeMode,
                        lang = state.lang,
                        hideNavTrends = state.hideNavTrends,
                        hideNavConcerts = state.hideNavConcerts,
                        hideNavNonMusic = state.hideNavNonMusic,
                        likesCover = state.resolvedLikesCover,
                        onSelectRoute = store::navigate,
                        onToggleCollapse = store::toggleSidebar,
                        onOpenPin = store::openPin,
                        onUnpinPin = { pin -> store.togglePin(pin.target) },
                        onOpenHistory = { store.navigate(AppRoute.History) },
                        onToggleTheme = store::toggleTheme,
                        onSetDarkTheme = store::setDarkTheme,
                        onSetThemeMode = store::setThemeMode,
                        onSelectLang = store::requestLangChange,
                        onOpenSettings = { store.navigate(AppRoute.Settings) },
                        onOpenShortcuts = { store.openModal(ActiveModal.Shortcuts) },
                        onOpenAvatar = state.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                            { store.openImageViewer(url, state.accountName.ifEmpty { state.accountLogin }, round = true) }
                        },
                        onLogout = onLogout,
                        onOpenDevTools = { store.navigate(AppRoute.SettingsDetail(SettingsSection.DevTools)) },
                        subtleOnWave = isWave,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .then(if (isWave) Modifier.background(waveBaseBg) else Modifier),
                    )
                }
                renderNavbar()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    // Content Frame: seamless background on WavePage (no border), rounded 16dp frame on other pages.
                    // Right TrackInfoSidePanel overlays main content instead of squeezing it.
                    val frameDpSpec = if (state.effectiveLightMode) snap() else tween<Dp>(240, easing = FastOutSlowInEasing)
                    val frameFloatSpec = if (state.effectiveLightMode) snap() else tween<Float>(240, easing = FastOutSlowInEasing)
                    val frameColorSpec = if (state.effectiveLightMode) snap() else tween<Color>(240, easing = FastOutSlowInEasing)
                    val frameTopPadding by animateDpAsState(
                        targetValue = if (isWave) 0.dp else desktopContentFrameTopPadding(windowTop),
                        animationSpec = frameDpSpec,
                        label = "desktopFrameTopPadding",
                    )
                    val frameHorizontalPadding by animateDpAsState(
                        targetValue = if (isWave) 0.dp else 12.dp,
                        animationSpec = frameDpSpec,
                        label = "desktopFrameHorizontalPadding",
                    )
                    val frameCornerRadius by animateDpAsState(
                        targetValue = if (isWave) 0.dp else sizes.radiusSizeXl,
                        animationSpec = frameDpSpec,
                        label = "desktopFrameCornerRadius",
                    )
                    val frameBorderAlpha by animateFloatAsState(
                        targetValue = if (isWave) 0f else 1f,
                        animationSpec = frameFloatSpec,
                        label = "desktopFrameBorderAlpha",
                    )
                    val frameBgColor by animateColorAsState(
                        targetValue = if (isWave) waveBaseBg else colors.backgroundColorPrimaryEnabledContent,
                        animationSpec = frameColorSpec,
                        label = "desktopFrameBgColor",
                    )
                    val animatedFrameShape = RoundedCornerShape(frameCornerRadius.coerceAtLeast(0.dp))
                    val trackPanel = state.trackInfoPanel
                    var lastTrackPanel by remember { mutableStateOf(trackPanel) }
                    if (trackPanel != null) {
                        lastTrackPanel = trackPanel
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .then(
                                if (frameBorderAlpha < 0.999f) {
                                    Modifier.background(waveBaseBg.copy(alpha = waveBaseBg.alpha * (1f - frameBorderAlpha)))
                                } else {
                                    Modifier
                                },
                            )
                            .padding(
                                top = frameTopPadding.coerceAtLeast(0.dp),
                                start = frameHorizontalPadding.coerceAtLeast(0.dp),
                                end = frameHorizontalPadding.coerceAtLeast(0.dp),
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(animatedFrameShape)
                                .background(frameBgColor)
                                .then(
                                    if (state.isNewYearThemeActive && frameBorderAlpha > 0.01f) {
                                        Modifier.background(
                                            brush = WinterPalette.ambientFrostGlowBrush(isDark),
                                            alpha = frameBorderAlpha,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .then(
                                    if (frameBorderAlpha > 0.01f) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = colors.outlineColorPrimaryDisabled.copy(
                                                alpha = colors.outlineColorPrimaryDisabled.alpha * frameBorderAlpha,
                                            ),
                                            shape = animatedFrameShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            CompositionLocalProvider(LocalRouteScrollScopeId provides state.routeEntryId) {
                                pageContent(false)
                            }
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = trackPanel != null,
                            enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 6 },
                            exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { it / 8 },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .then(
                                    if (isWave) {
                                        Modifier.padding(top = 8.dp + windowTop, end = 12.dp, bottom = 12.dp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .width(if (shellWidth < 1100.dp) 310.dp else 356.dp),
                        ) {
                            val activePanel = trackPanel ?: lastTrackPanel
                            if (activePanel != null) {
                                TrackInfoSidePanel(
                                    panel = activePanel,
                                    likedTrackIds = state.likedTrackIds,
                                    currentTrackId = state.player.currentTrack?.id,
                                    isPlaying = state.player.isPlaying,
                                    onClose = store::closeTrackInfoPanel,
                                    onPlayTrack = { t ->
                                        if (t.id == state.player.currentTrack?.id) {
                                            store.togglePlayPause()
                                        } else {
                                            store.playQueue(
                                                tracks = listOf(t),
                                                startIndex = 0,
                                                sourceTitle = t.title,
                                                sourceHeader = strings.track,
                                            )
                                        }
                                    },
                                    onToggleLike = store::toggleLike,
                                    onOpenAlbum = { target, title -> store.openTarget(target, title) },
                                    onOpenArtist = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                                    onOpenFullLyrics = { store.toggleSidePanel(PlayerSidePanel.Lyrics) },
                                    onPlaySimilar = { tracks, idx ->
                                        store.playOrToggleQueueTrack(tracks, idx, strings.similarTracks, sourceHeader = strings.similarTracks)
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .shadow(
                                            elevation = 24.dp,
                                            shape = animatedFrameShape,
                                            ambientColor = Color.Black.copy(alpha = 0.45f),
                                            spotColor = Color.Black.copy(alpha = 0.55f),
                                        ),
                                )
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = !isWave,
                        enter = if (state.effectiveLightMode) {
                            EnterTransition.None
                        } else {
                            expandVertically(
                                animationSpec = tween(240, easing = FastOutSlowInEasing),
                                expandFrom = Alignment.Bottom,
                            ) + fadeIn(tween(200, easing = FastOutSlowInEasing))
                        },
                        exit = if (state.effectiveLightMode) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(
                                animationSpec = tween(200, easing = FastOutSlowInEasing),
                                shrinkTowards = Alignment.Bottom,
                            ) + fadeOut(tween(140, easing = FastOutSlowInEasing))
                        },
                    ) {
                        Column {
                            Spacer(Modifier.height(sizes.spacerSizeM))
                            DesktopPlayerBar(
                                player = state.player,
                                audioQuality = state.audioQuality,
                                isLiked = state.player.currentTrack?.id in state.likedTrackIds,
                                isDisliked = state.player.currentTrack?.id in state.dislikedTrackIds,
                                onTogglePlay = store::togglePlayPause,
                                onPrev = store::prevTrack,
                                onPrevForce = { store.prevTrack(force = true) },
                                onNext = store::nextTrack,
                                onSeek = store::seekTo,
                                onSeekBy = store::seekBy,
                                onToggleLike = { state.player.currentTrack?.let(store::toggleLike) },
                                onToggleDislike = { state.player.currentTrack?.let(store::toggleDislike) },
                                onToggleShuffle = store::toggleShuffle,
                                onCycleRepeat = store::cycleRepeat,
                                onVolumeChange = store::setVolume,
                                onToggleMute = store::toggleMute,
                                onOpenQueue = { store.toggleSidePanel(PlayerSidePanel.Queue) },
                                onOpenLyrics = { store.toggleSidePanel(PlayerSidePanel.Lyrics) },
                                onOpenSoundSettings = {
                                    if (state.activeModal is ActiveModal.SoundSettings) {
                                        store.closeModal()
                                    } else {
                                        store.openModal(ActiveModal.SoundSettings)
                                    }
                                },
                                soundSettingsOpen = state.activeModal is ActiveModal.SoundSettings,
                                onOpenFullscreen = { store.setFullscreen(true) },
                                onOpenTrackMenu = { track -> store.openModal(ActiveModal.TrackMenu(track)) },
                                onArtistClick = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                                onTrackTitleClick = { track -> store.onTrackTitleClick(track) },
                                transitionStartFraction = transitionStartFraction,
                                activeMixVisual = state.activeMixVisual,
                                mixTransitionAnimation = state.mixTransitionAnimation && !state.effectiveLightMode,
                                positionSecFlow = store.playbackPositionSec,
                                isAnimationActive = !state.player.fullscreenOpen,
                                cloudSync = state.cloudSync,
                                onTakeOverHere = store.cloudSyncController::takeOverPlaybackHere,
                                onTransferTo = store.cloudSyncController::transferPlaybackTo,
                                onDeviceVolumeChange = store.cloudSyncController::setDeviceVolume,
                                onTogglePrivateGroup = store::setCloudSyncPrivateGroup,
                                onReconnectSync = store.cloudSyncController::reconnectNow,
                                onOpenSyncSettings = {
                                    store.navigate(AppRoute.SettingsDetail(SettingsSection.GeneralPlayback))
                                },
                                onToggleSimultaneousPlayback = store.cloudSyncController::setSimultaneousPlayback,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            )
                        }
                    }
                }
            }
        }

        if (state.isNewYearThemeActive && !isWave && !state.effectiveLightMode) {
            WinterSnowOverlay(
                animate = state.waveMotion,
                smoothMotion = state.smoothMotion,
                active = !state.player.fullscreenOpen &&
                    !state.showOnboarding &&
                    state.activeModal == null &&
                    !state.trailerSheet.open &&
                    !(narrow && state.trackInfoPanel != null) &&
                    !LocalSplashVisible.current,
                darkTheme = isDark,
                flakeCount = if (narrow) 22 else 30,
                alphaScale = if (isDark) 0.42f else 0.38f,
                speedScale = 0.78f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(
            visible = state.player.fullscreenOpen,
            enter = if (state.effectiveLightMode) {
                EnterTransition.None
            } else {
                fadeIn(tween(if (narrow) 240 else 220, easing = FastOutSlowInEasing)) +
                    slideInVertically(tween(if (narrow) 300 else 240, easing = FastOutSlowInEasing)) { if (narrow) it / 3 else it / 18 } +
                    scaleIn(tween(if (narrow) 300 else 240, easing = FastOutSlowInEasing), initialScale = if (narrow) 0.92f else 1f)
            },
            exit = if (state.effectiveLightMode) {
                ExitTransition.None
            } else {
                fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                    slideOutVertically(tween(if (narrow) 220 else 180, easing = FastOutSlowInEasing)) { if (narrow) it / 3 else it / 18 } +
                    scaleOut(tween(if (narrow) 220 else 180, easing = FastOutSlowInEasing), targetScale = if (narrow) 0.92f else 1f)
            },
        ) {
            val lyricsSyncActions = remember(
                state.player.lyricsAligning,
                state.player.lyricsAlignProgress,
                state.player.lyricsAlignError,
                store,
            ) {
                LyricsSyncActions(
                    aligning = state.player.lyricsAligning,
                    progress = state.player.lyricsAlignProgress,
                    error = state.player.lyricsAlignError,
                    modelStateFlow = store.lyricsModelState,
                    onSyncTrack = { store.syncCurrentTrackLyrics(autoDownloadIfMissing = true) },
                    onCancelModelDownload = store::cancelLyricsSyncModelDownload,
                )
            }
            val trackProfiles by store.trackProfiles.collectAsState()
            val currentTrackKey = state.player.currentTrack?.id?.let { id ->
                val profile = trackProfiles[id]
                profile?.camelotKey ?: profile?.musicalKey
            }
            val lyricsAiActions = remember(
                state.player.lyrics,
                currentTrackKey,
                state.autoSyncLyrics,
                state.djAiAnalysisEnabled,
                state.aiDisabledByLightMode,
                state.karaokeActive,
                state.karaokeVocalLevel,
                state.karaokeDefaultVocalLevel,
                state.karaokeSeparating,
                state.karaokeProgress,
                state.karaokeError,
                store,
            ) {
                LyricsAiActions(
                    karaokeActive = state.karaokeActive,
                    karaokeVocalLevel = if (state.karaokeActive) state.karaokeVocalLevel else state.karaokeDefaultVocalLevel,
                    karaokeSeparating = state.karaokeSeparating,
                    karaokeProgress = state.karaokeProgress,
                    karaokeError = state.karaokeError,
                    aiModelStatesFlow = store.aiModelStates,
                    onCancelModelDownload = store::cancelAiModelDownload,
                    onToggleKaraoke = store::toggleKaraoke,
                    onSetKaraokeVocalLevel = store::setKaraokeVocalLevel,
                    onCancelKaraokeSeparation = store::cancelKaraokeSeparation,
                    autoSyncLyrics = state.autoSyncLyrics,
                    djAiAnalysisEnabled = state.djAiAnalysisEnabled,
                    aiDisabledByLightMode = state.aiDisabledByLightMode,
                    onSetAutoSyncLyrics = { next ->
                        store.setAutoSyncLyrics(next)
                        if (next && !com.yawave.app.lyrics.LyricsModelManager.isModelReady()) {
                            store.downloadLyricsSyncModel(syncCurrentAfter = true)
                        }
                    },
                    onSetDjAiAnalysisEnabled = store::setDjAiAnalysisEnabled,
                    hasLyrics = hasAvailableLyricsContent(state.player.lyrics),
                    hasSyncedLyrics = state.player.lyrics?.synced?.isNotEmpty() == true,
                    currentTrackKey = currentTrackKey,
                    onOpenAiSettings = store::openAiSettings,
                )
            }
            CompositionLocalProvider(
                LocalLyricsSyncActions provides lyricsSyncActions,
                LocalLyricsAiActions provides lyricsAiActions,
            ) {
            if (state.devNewFullscreenPlayer) {
                FullscreenPlayerV2(
                    player = state.player,
                    narrow = narrow,
                    settings = state.fullscreenV2Settings,
                    likedTrackIds = state.likedTrackIds,
                    dislikedTrackIds = state.dislikedTrackIds,
                    likedArtistIds = state.likedArtistIds,
                    ownPlaylists = ownPlaylists,
                    blurredBg = (if (narrow || com.yawave.app.getPlatform().isMobile) true else state.playerBlurredBg) && !state.effectiveLightMode,
                    beatPulse = state.playerBeatPulse && !state.effectiveLightMode,
                    coverShake = if (narrow || com.yawave.app.getPlatform().isMobile) false else (state.playerCoverShake && !state.effectiveLightMode),
                    pulseSharpness = state.playerPulseSharpness,
                    waveFps = state.waveFps,
                    activeMixVisual = state.activeMixVisual,
                    mixTransitionAnimation = state.mixTransitionAnimation && !state.effectiveLightMode,
                    playerVideoClips = state.playerVideoClips && !state.effectiveLightMode,
                    coverTransitionStyle = if (state.coverTransitionStyle == CoverTransitionStyle.Spin && !state.devFullscreenCoverSpin) {
                        CoverTransitionStyle.DepthDissolve
                    } else {
                        state.coverTransitionStyle
                    },
                    fullscreenCoverSpinEnabled = true,
                    api = store.api,
                    offlineMode = state.offlineMode,
                    trackProfilesFlow = store.trackProfiles,
                    transitionStartFraction = transitionStartFraction,
                    positionSecFlow = store.playbackPositionSec,
                    cloudSync = state.cloudSync,
                    onClose = { store.setFullscreen(false) },
                    onTogglePlay = store::togglePlayPause,
                    onPrev = store::prevTrack,
                    onPrevForce = { store.prevTrack(force = true) },
                    onNext = store::nextTrack,
                    onSeek = store::seekTo,
                    onVolumeChange = { vol -> store.setVolume(vol) },
                    onToggleMute = store::toggleMute,
                    onToggleLike = store::toggleLike,
                    onToggleDislike = store::toggleDislike,
                    onToggleLikeArtist = store::toggleLikeArtist,
                    onToggleShuffle = store::toggleShuffle,
                    onCycleRepeat = store::cycleRepeat,
                    onSelectSidePanel = { panel -> store.toggleSidePanel(panel) },
                    onSelectQueueIndex = store::selectQueueIndex,
                    onOpenAlbum = { _, _ ->
                        state.player.currentTrack?.let(store::onTrackTitleClick)
                    },
                    onArtistClick = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                    onStartTrackWave = { track ->
                        store.startTrackWave(track)
                        store.setFullscreen(false)
                    },
                    onAddToPlaylist = store::addTrackToPlaylist,
                    onCreatePlaylist = { store.openModal(ActiveModal.CreatePlaylist) },
                    onOpenSoundSettings = { store.openModal(ActiveModal.SoundSettings) },
                    onOpenTrackAbout = { track ->
                        store.setFullscreen(false)
                        store.openTrackInfoPanel(track)
                    },
                    onShareTrack = shareTrackAction,
                    onStartSleepTimer = store::startSleepTimer,
                    onCancelSleepTimer = store::cancelSleepTimer,
                    onGetCachedArtistBrief = store::cachedArtistBrief,
                    onFetchArtistBrief = store::fetchArtistBrief,
                    onTakeOverHere = store.cloudSyncController::takeOverPlaybackHere,
                    onTransferTo = store.cloudSyncController::transferPlaybackTo,
                    onDeviceVolumeChange = store.cloudSyncController::setDeviceVolume,
                    onTogglePrivateGroup = store::setCloudSyncPrivateGroup,
                    onReconnectSync = store.cloudSyncController::reconnectNow,
                    onOpenSyncSettings = {
                        store.setFullscreen(false)
                        store.navigate(AppRoute.SettingsDetail(SettingsSection.GeneralPlayback))
                    },
                    onToggleSimultaneousPlayback = store.cloudSyncController::setSimultaneousPlayback,
                    externalOverlayOpen = state.activeModal != null,
                    onSwitchToClassicPlayer = { store.setDevNewFullscreenPlayer(false) },
                )
            } else {
                FullscreenPlayer(
                player = state.player,
                narrow = narrow,
                likedTrackIds = state.likedTrackIds,
                dislikedTrackIds = state.dislikedTrackIds,
                likedArtistIds = state.likedArtistIds,
                ownPlaylists = ownPlaylists,
                blurredBg = (if (narrow || com.yawave.app.getPlatform().isMobile) true else state.playerBlurredBg) && !state.effectiveLightMode,
                beatPulse = state.playerBeatPulse && !state.effectiveLightMode,
                coverShake = if (narrow || com.yawave.app.getPlatform().isMobile) false else (state.playerCoverShake && !state.effectiveLightMode),
                pulseSharpness = state.playerPulseSharpness,
                waveFps = state.waveFps,
                activeMixVisual = state.activeMixVisual,
                mixTransitionAnimation = state.mixTransitionAnimation && !state.effectiveLightMode,
                fullscreenCoverSpinEnabled = state.devFullscreenCoverSpin,
                fullscreenCoverSpinAttachedControls = state.devFullscreenCoverSpinAttachedControls,
                onClose = { store.setFullscreen(false) },
                onTogglePlay = store::togglePlayPause,
                onPrev = store::prevTrack,
                onPrevForce = { store.prevTrack(force = true) },
                onNext = store::nextTrack,
                onSeek = store::seekTo,
                onSeekBy = store::seekBy,
                onToggleLike = store::toggleLike,
                onToggleDislike = store::toggleDislike,
                onToggleLikeArtist = store::toggleLikeArtist,
                onToggleShuffle = store::toggleShuffle,
                onCycleRepeat = store::cycleRepeat,
                onVolumeChange = { vol -> store.setVolume(vol) },
                onToggleMute = store::toggleMute,
                onSelectSidePanel = { panel ->
                    store.toggleSidePanel(panel)
                },
                onSelectQueueIndex = store::selectQueueIndex,
                onPlaySimilar = { tracks, idx -> store.playOrToggleQueueTrack(tracks, idx, strings.similarTracks) },
                onOpenAlbum = { _, _ ->
                    state.player.currentTrack?.let(store::onTrackTitleClick)
                },
                onArtistClick = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                onStartTrackWave = { track ->
                    store.startTrackWave(track)
                    store.setFullscreen(false)
                },
                onAddToPlaylist = store::addTrackToPlaylist,
                onCreatePlaylist = { store.openModal(ActiveModal.CreatePlaylist) },
                onOpenSoundSettings = { store.openModal(ActiveModal.SoundSettings) },
                onOpenTrackAbout = { track ->
                    store.setFullscreen(false)
                    store.openTrackInfoPanel(track)
                },
                onShareTrack = shareTrackAction,
                onStartSleepTimer = store::startSleepTimer,
                onCancelSleepTimer = store::cancelSleepTimer,
                onGetCachedArtistBrief = store::cachedArtistBrief,
                onFetchArtistBrief = store::fetchArtistBrief,
                transitionStartFraction = transitionStartFraction,
                positionSecFlow = store.playbackPositionSec,
                cloudSync = state.cloudSync,
                onTakeOverHere = store.cloudSyncController::takeOverPlaybackHere,
                onTransferTo = store.cloudSyncController::transferPlaybackTo,
                onDeviceVolumeChange = store.cloudSyncController::setDeviceVolume,
                onTogglePrivateGroup = store::setCloudSyncPrivateGroup,
                onReconnectSync = store.cloudSyncController::reconnectNow,
                onOpenSyncSettings = {
                    store.setFullscreen(false)
                    store.navigate(AppRoute.SettingsDetail(SettingsSection.GeneralPlayback))
                },
                onToggleSimultaneousPlayback = store.cloudSyncController::setSimultaneousPlayback,
                playerVideoClips = state.playerVideoClips && !state.effectiveLightMode,
                api = store.api,
                offlineMode = state.offlineMode,
                showNewPlayerPromo = !state.fullscreenV2PromoDismissed,
                onTryNewPlayer = { store.setDevNewFullscreenPlayer(true) },
                onDismissNewPlayerPromo = { store.setFullscreenV2PromoDismissed(true) },
            )
            }
            }
        }

        var lastNarrowTrackPanel by remember { mutableStateOf(state.trackInfoPanel) }
        if (state.trackInfoPanel != null) {
            lastNarrowTrackPanel = state.trackInfoPanel
        }
        AnimatedVisibility(
            visible = narrow && state.trackInfoPanel != null,
            enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 4 } +
                scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.92f),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it / 4 } +
                scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 0.92f),
        ) {
            val activeNarrowPanel = state.trackInfoPanel ?: lastNarrowTrackPanel
            if (activeNarrowPanel != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f))
                        .safeDrawingPadding()
                        .padding(top = windowTop)
                        .padding(12.dp),
                ) {
                    TrackInfoSidePanel(
                        panel = activeNarrowPanel,
                        likedTrackIds = state.likedTrackIds,
                        currentTrackId = state.player.currentTrack?.id,
                        isPlaying = state.player.isPlaying,
                        onClose = store::closeTrackInfoPanel,
                        onPlayTrack = { t ->
                            if (t.id == state.player.currentTrack?.id) {
                                store.togglePlayPause()
                            } else {
                                store.playQueue(listOf(t), 0, t.title, sourceHeader = strings.track)
                            }
                        },
                        onToggleLike = store::toggleLike,
                        onOpenAlbum = { target, title ->
                            store.closeTrackInfoPanel()
                            store.openTarget(target, title)
                        },
                        onOpenArtist = { artistId ->
                            store.closeTrackInfoPanel()
                            store.navigate(AppRoute.Artist(artistId))
                        },
                        onOpenFullLyrics = {
                            store.closeTrackInfoPanel()
                            store.toggleSidePanel(PlayerSidePanel.Lyrics)
                        },
                        onPlaySimilar = { tracks, idx ->
                            store.playOrToggleQueueTrack(tracks, idx, strings.similarTracks, sourceHeader = strings.similarTracks)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        var lastTrailerSheet by remember { mutableStateOf(state.trailerSheet) }
        if (state.trailerSheet.open) {
            lastTrailerSheet = state.trailerSheet
        }
        AnimatedVisibility(
            visible = narrow && state.trailerSheet.open,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize(),
        ) {
            MobileTrailerSheet(
                trailerSheet = if (state.trailerSheet.open) state.trailerSheet else lastTrailerSheet,
                player = state.player,
                likedTrackIds = state.likedTrackIds,
                onClose = store::closeTrailerSheet,
                onTogglePlayPause = store::toggleTrailerPlayPause,
                onTrackClick = store::playTrailerTrack,
                onToggleLike = store::toggleLike,
                onMore = { track -> store.openModal(ActiveModal.TrackMenu(track)) },
                onListenFull = store::listenFullFromTrailer,
                positionSecFlow = store.playbackPositionSec,
                sheetModifier = Modifier.animateEnterExit(
                    enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
                    exit = slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it },
                ),
            )
        }

        var lastModal by remember { mutableStateOf(state.activeModal) }
        if (state.activeModal != null) {
            lastModal = state.activeModal
        }
        AnimatedVisibility(
            visible = state.activeModal != null,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize(),
        ) {
            lastModal?.let { modal ->
                modalOverlay(modal, onLogout)
            }
        }

        AppUpdateBannerOverlay(
            client = store.api.client,
            visibleWhen = state.activeModal == null && !state.player.fullscreenOpen,
            narrow = narrow,
            modifier = Modifier.align(if (narrow) Alignment.TopCenter else Alignment.TopEnd).padding(top = windowTop),
        )

        val offlineBannerBottomPadding = if (narrow) {
            val showBar = !state.route.isSettingsDestination()
            val showMini = showBar && state.route !is AppRoute.Wave
            (if (showBar) 60.dp else 0.dp) + (if (showMini) 68.dp else 0.dp) + 12.dp
        } else {
            if (isWave) 24.dp else 96.dp
        }
        val protectionBanner = state.protectionBanner
        val showProtectionBanner = shouldShowProtectionBanner(state = state, narrow = narrow)
        val showOfflineBanner = state.showOfflineModePrompt &&
            !showProtectionBanner &&
            state.activeModal == null &&
            !state.player.fullscreenOpen &&
            !state.trailerSheet.open &&
            !(narrow && state.trackInfoPanel != null)
        AnimatedVisibility(
            visible = showProtectionBanner,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 2 },
            exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = offlineBannerBottomPadding),
        ) {
            val activeBanner = protectionBanner
            if (activeBanner != null && activeBanner.kind != ProtectionEventKind.None) {
                AccountProtectionBanner(
                    banner = activeBanner,
                    hasDownloadedTracks = state.downloadedTracks.isNotEmpty(),
                    onSwitchOfflineMode = { store.setOfflineMode(true) },
                    onSwitchOfflineWave = store::startOfflineWave,
                    onOpenCaptcha = store::openCaptchaVerification,
                    onRetry = store::retryAfterProtectionCooldown,
                )
            }
        }
        AnimatedVisibility(
            visible = showOfflineBanner,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 2 },
            exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = offlineBannerBottomPadding),
        ) {
            val bannerShape = RoundedCornerShape(16.dp)
            val typo = YaWaveTheme.typography
            Row(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .shadow(elevation = 12.dp, shape = bannerShape)
                    .clip(bannerShape)
                    .background(colors.backgroundColorPrimaryEnabledPopover)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, bannerShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.controlsColorSecondaryDefaultEnabled),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Exclamation,
                        size = 18.dp,
                        tint = colors.controlsColorPrimaryTextEnabledVariant,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = strings.offlinePromptTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeLabelM,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = strings.offlinePromptSubtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelXs,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                YaPillButton(
                    text = strings.offlinePromptEnable,
                    primary = true,
                    height = 34.dp,
                    onClick = store::acceptOfflineModeSuggestion,
                )
                YaCircleButton(
                    icon = YaIconId.CloseSmall,
                    size = 30.dp,
                    iconSize = 14.dp,
                    contentDescription = strings.close,
                    onClick = store::dismissOfflineModeSuggestion,
                )
            }
        }

        var lastToast by remember { mutableStateOf(state.toast) }
        if (state.toast != null) {
            lastToast = state.toast
        }
        val toastBottomPadding = if (showOfflineBanner || showProtectionBanner) {
            maxOf(if (narrow) 132.dp else 96.dp, offlineBannerBottomPadding + 84.dp)
        } else {
            if (narrow) 132.dp else 96.dp
        }
        AnimatedVisibility(
            visible = state.toast != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = toastBottomPadding),
        ) {
            val msg = state.toast ?: lastToast.orEmpty()
            val toastShape = RoundedCornerShape(100.dp)
            Box(
                modifier = Modifier
                    .shadow(12.dp, toastShape, ambientColor = Color(0x66000000), spotColor = Color(0x66000000))
                    .clip(toastShape)
                    .background(colors.backgroundColorPrimaryEnabledPopover)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, toastShape)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(
                    text = msg,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = YaWaveTheme.typography.fontSizeLabelM,
                )
            }
        }
        if (state.devShowPerfOverlay) {
            DevPerfOverlayPill(
                routeName = state.route::class.simpleName.orEmpty(),
                playbackLabel = if (state.player.isPlaying) "PLAY" else "PAUSE",
                ynisonLabel = state.cloudSync.connectionState.name,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(top = windowTop + 6.dp, start = 10.dp),
            )
        }
        }
    }
    }
}

@Composable
private fun DevPerfOverlayPill(
    routeName: String,
    playbackLabel: String,
    ynisonLabel: String,
    modifier: Modifier = Modifier,
) {
    var fps by remember { mutableIntStateOf(0) }
    var maxFrameMs by remember { mutableIntStateOf(0) }
    var metrics by remember { mutableStateOf(PerfMetricsSnapshot()) }

    LaunchedEffect(Unit) {
        var frameCount = 0
        var windowStartNs = 0L
        var prevFrameNs = 0L
        var windowMaxDeltaNs = 0L
        while (true) {
            withFrameNanos { frameTimeNs ->
                if (windowStartNs == 0L) {
                    windowStartNs = frameTimeNs
                }
                if (prevFrameNs != 0L) {
                    val deltaNs = (frameTimeNs - prevFrameNs).coerceAtLeast(0L)
                    if (deltaNs > windowMaxDeltaNs) {
                        windowMaxDeltaNs = deltaNs
                    }
                }
                prevFrameNs = frameTimeNs
                frameCount++
                val elapsedNs = frameTimeNs - windowStartNs
                if (elapsedNs >= 500_000_000L) {
                    fps = ((frameCount * 1_000_000_000L) / elapsedNs).toInt().coerceIn(0, 999)
                    maxFrameMs = (windowMaxDeltaNs / 1_000_000L).toInt().coerceIn(0, 9999)
                    frameCount = 0
                    windowStartNs = frameTimeNs
                    windowMaxDeltaNs = 0L
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            metrics = withContext(Dispatchers.Default) {
                PlatformPerfMetrics.sample()
            }
            delay(1000L)
        }
    }

    val cpuText = metrics.cpuPercent?.let { "$it%" } ?: "--"
    val gpuText = metrics.gpuLabel ?: "--"
    val ramText = metrics.ramUsedMb?.let { "${it}M" } ?: "--"

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = "${fps} FPS (${maxFrameMs}ms) · $routeName · $playbackLabel · $ynisonLabel",
                color = Color(0xFF9EF7B0),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "CPU $cpuText · GPU $gpuText · RAM $ramText",
                color = Color(0xFFB8E6FF),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun shouldShowProtectionBanner(
    state: AppUiState,
    narrow: Boolean = false,
): Boolean {
    val banner = state.protectionBanner ?: return false
    if (banner.kind == ProtectionEventKind.None) return false
    if (state.offlineMode) return false
    if (banner.kind == ProtectionEventKind.WaveShadowbanned &&
        state.wave.playbackMode == WavePlaybackMode.Offline
    ) {
        return false
    }
    return state.activeModal == null &&
        !state.player.fullscreenOpen &&
        !state.trailerSheet.open &&
        !(narrow && state.trackInfoPanel != null)
}

@Composable
internal fun AccountProtectionBanner(
    banner: AccountProtectionBannerState,
    hasDownloadedTracks: Boolean,
    onSwitchOfflineMode: () -> Unit,
    onSwitchOfflineWave: () -> Unit,
    onOpenCaptcha: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: () -> Long = ::currentEpochMillis,
) {
    if (banner.kind == ProtectionEventKind.None) return
    val colors = YaWaveTheme.colors
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val bannerShape = RoundedCornerShape(16.dp)

    var remainingSec by remember(banner.kind, banner.blockedUntilEpochMs) {
        mutableStateOf(((banner.blockedUntilEpochMs - nowMs()).coerceAtLeast(0L) + 999L) / 1_000L)
    }
    LaunchedEffect(banner.kind, banner.blockedUntilEpochMs) {
        if (banner.kind != ProtectionEventKind.RateLimited) return@LaunchedEffect
        while (true) {
            val next = ((banner.blockedUntilEpochMs - nowMs()).coerceAtLeast(0L) + 999L) / 1_000L
            remainingSec = next
            if (next <= 0L) break
            delay(1_000L)
        }
    }

    val title = when (banner.kind) {
        ProtectionEventKind.RateLimited -> strings.protectionRateLimitTitle
        ProtectionEventKind.CaptchaRequired -> strings.protectionCaptchaTitle
        ProtectionEventKind.AccessRestricted -> strings.protectionRestrictedTitle
        ProtectionEventKind.WaveShadowbanned -> strings.protectionWaveShadowbanTitle
        ProtectionEventKind.None -> ""
    }
    val subtitle = when (banner.kind) {
        ProtectionEventKind.RateLimited -> strings.protectionRateLimitSubtitle(remainingSec)
        ProtectionEventKind.CaptchaRequired -> strings.protectionCaptchaSubtitle
        ProtectionEventKind.AccessRestricted -> strings.protectionRestrictedSubtitle
        ProtectionEventKind.WaveShadowbanned -> strings.protectionWaveShadowbanSubtitle
        ProtectionEventKind.None -> ""
    }

    Column(
        modifier = modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .shadow(elevation = 12.dp, shape = bannerShape)
            .clip(bannerShape)
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, bannerShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorSecondaryDefaultEnabled),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.Exclamation,
                    size = 18.dp,
                    tint = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (banner.kind) {
                ProtectionEventKind.RateLimited,
                ProtectionEventKind.AccessRestricted,
                -> YaPillButton(
                    text = strings.protectionSwitchOfflineMode,
                    primary = true,
                    height = 34.dp,
                    onClick = onSwitchOfflineMode,
                )
                ProtectionEventKind.WaveShadowbanned -> if (hasDownloadedTracks) {
                    YaPillButton(
                        text = strings.protectionSwitchOfflineWave,
                        primary = true,
                        height = 34.dp,
                        onClick = onSwitchOfflineWave,
                    )
                }
                ProtectionEventKind.CaptchaRequired,
                ProtectionEventKind.None,
                -> Unit
            }
        }
        if (banner.kind == ProtectionEventKind.CaptchaRequired) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                YaPillButton(
                    text = strings.protectionRetry,
                    primary = false,
                    height = 34.dp,
                    onClick = onRetry,
                )
                YaPillButton(
                    text = strings.protectionOpenYandex,
                    primary = true,
                    height = 34.dp,
                    onClick = onOpenCaptcha,
                )
            }
        }
    }
}
