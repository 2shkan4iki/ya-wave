package com.yawave.app.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.AutoDjPlanner
import com.yawave.app.audio.DjAutoScope
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjInPhraseTarget
import com.yawave.app.audio.DjMixInMode
import com.yawave.app.audio.DjMixOutMode
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPhraseZone
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.shell.AppShell
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStorageBreakdown
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.state.SloplessMode
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.WaveAnimationStyle
import com.yawave.app.ui.theme.YaWaveTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalComposeUiApi::class)
class SettingsPageRenderTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }),
    )

    @Test
    fun settingsPageRendersInWideNarrowDarkLightAndBoundaryStates() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val states = listOf(
            // Wide dark with crossfade slider, EQ enabled, canBack = true
            Triple(
                AppUiState(
                    route = AppRoute.Settings,
                    canBack = true,
                    darkTheme = true,
                    themeMode = ThemeMode.Dark,
                    customAccent = true,
                    waveAnimationStyle = WaveAnimationStyle.Aura,
                    waveMotion = true,
                    smoothMotion = true,
                    crossfade = true,
                    crossfadeSecs = 6,
                    autostart = true,
                    lessAi = true,
                    audioQuality = 0,
                    eq = AudioEqSettings(enabled = true),
                    accountName = "Test User",
                    accountLogin = "testuser",
                ),
                1280 to 900,
                false to true,
            ),
            // Wide light with empty account, crossfade off, lite mode, EQ disabled, canBack = false
            Triple(
                AppUiState(
                    route = AppRoute.Settings,
                    canBack = false,
                    darkTheme = false,
                    themeMode = ThemeMode.Light,
                    smoothMotion = false,
                    crossfade = false,
                    audioQuality = 2,
                    eq = AudioEqSettings(enabled = false),
                    accountName = "",
                    accountLogin = "",
                ),
                1024 to 768,
                false to false,
            ),
            // Narrow dark with crossfade boundary = 1s
            Triple(
                AppUiState(
                    route = AppRoute.Settings,
                    canBack = true,
                    darkTheme = true,
                    themeMode = ThemeMode.System,
                    crossfade = true,
                    crossfadeSecs = 1,
                    audioQuality = 1,
                    lang = "en",
                    accountLogin = "mobile_user",
                ),
                420 to 800,
                true to true,
            ),
            // Narrow light with crossfade boundary = 10s
            Triple(
                AppUiState(
                    route = AppRoute.Settings,
                    canBack = true,
                    darkTheme = false,
                    crossfade = true,
                    crossfadeSecs = 10,
                ),
                390 to 844,
                true to false,
            ),
        )

        for ((uiState, dims, layout) in states) {
            val (narrow, dark) = layout
            val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                YaWaveTheme(dark = dark) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        SettingsPage(
                            state = uiState,
                            store = store,
                            narrow = narrow,
                            onLogout = {},
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(dims.first, img.width)
                assertEquals(dims.second, img.height)
            } finally {
                scene.close()
            }
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun settingsModalsRenderCleanlyInDarkAndLightThemes() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val baseState = AppUiState(
            route = AppRoute.Settings,
            eq = AudioEqSettings(enabled = true),
            accountName = "Test User",
            accountLogin = "testuser",
            capturingHotkey = com.yawave.app.ui.state.HotkeyAction.TogglePlay to 0,
        )

        val modals = listOf(
            ActiveModal.Shortcuts,
            ActiveModal.About,
            ActiveModal.SoundSettings,
        )

        val viewports = listOf(960 to 720, 390 to 480)
        for (modal in modals) {
            for (dark in listOf(true, false)) {
                for ((w, h) in viewports) {
                    val scene = ImageComposeScene(width = w, height = h, density = Density(1f)) {
                        YaWaveTheme(dark = dark) {
                            CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                                ModalOverlay(
                                    modal = modal,
                                    state = baseState.copy(darkTheme = dark, activeModal = modal),
                                    store = store,
                                    onLogout = {},
                                )
                            }
                        }
                    }
                    try {
                        val img = scene.render()
                        assertEquals(w, img.width)
                        assertEquals(h, img.height)
                    } finally {
                        scene.close()
                    }
                }
            }
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun settingsStoreTransitionsWorkForModalsAndToggles() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        store.openModal(ActiveModal.About)
        assertEquals(ActiveModal.About, store.state.value.activeModal)
        store.closeModal()
        assertNull(store.state.value.activeModal)

        store.openModal(ActiveModal.Shortcuts)
        assertEquals(ActiveModal.Shortcuts, store.state.value.activeModal)
        store.closeModal()

        store.setSmoothMotion(false)
        assertFalse(store.state.value.smoothMotion)
        store.setSmoothMotion(true)
        assertTrue(store.state.value.smoothMotion)

        store.setCrossfade(true)
        assertTrue(store.state.value.crossfade)
        store.setCrossfadeSecs(0)
        assertEquals(1, store.state.value.crossfadeSecs)
        store.setCrossfadeSecs(99)
        assertEquals(10, store.state.value.crossfadeSecs)
        store.setCrossfadeSecs(7)
        assertEquals(7, store.state.value.crossfadeSecs)

        store.setAutostart(true)
        assertTrue(store.state.value.autostart)
        store.setNormalizeVolume(true)
        assertTrue(store.state.value.normalizeVolume)

        scope.cancel()
        api.close()
    }

    @Test
    fun crossfadeSecondsSliderRespondsToTapAndDragPointerEvents() {
        var current by mutableStateOf(5)
        // Total width 348dp = 300dp track + 48dp label; thumb 16dp => usable = 284px, start center = 8px, end center = 292px
        val scene = ImageComposeScene(width = 348, height = 40, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CrossfadeSecondsSlider(
                    value = current,
                    onValueChange = { current = it },
                )
            }
        }
        try {
            scene.render(0L)
            // Tap near right end of track (x = 292f) -> should pick maxValue (10)
            scene.sendPointerEvent(PointerEventType.Press, Offset(292f, 12f), timeMillis = 10L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(292f, 12f), timeMillis = 20L)
            scene.render(30_000_000L)
            assertEquals(10, current)

            // Drag from right end to left end (x = 8f) -> should pick minValue (1)
            scene.sendPointerEvent(PointerEventType.Press, Offset(292f, 12f), timeMillis = 100L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(150f, 12f), timeMillis = 120L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(8f, 12f), timeMillis = 140L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(8f, 12f), timeMillis = 160L)
            scene.render(200_000_000L)
            assertEquals(1, current)
        } finally {
            scene.close()
        }
    }

    @Test
    fun steppedSliderRespondsToTapAndDragAndResolvesUnlimitedAtEnd() {
        val speedOptions = listOf(256, 512, 1024, 2048, 5120, 0)
        assertEquals(5, resolveDownloadSpeedLimitIndex(0, speedOptions))
        assertEquals(5, resolveDownloadSpeedLimitIndex(-10, speedOptions))
        assertEquals(0, resolveDownloadSpeedLimitIndex(256, speedOptions))
        assertEquals(0, resolveDownloadSpeedLimitIndex(300, speedOptions))
        assertEquals(4, resolveDownloadSpeedLimitIndex(9999, speedOptions))

        val quotaOptions = listOf(
            250_000_000L,
            500_000_000L,
            1_000_000_000L,
            2_000_000_000L,
            4_000_000_000L,
            com.yawave.app.offline.OFFLINE_RESERVE_UNLIMITED,
        )
        assertEquals(5, resolveReserveQuotaIndex(com.yawave.app.offline.OFFLINE_RESERVE_UNLIMITED, quotaOptions))
        assertEquals(2, resolveReserveQuotaIndex(1_000_000_000L, quotaOptions))
        assertEquals(0, resolveReserveQuotaIndex(300_000_000L, quotaOptions))
        assertEquals(4, resolveReserveQuotaIndex(10_000_000_000L, quotaOptions))

        val labels = speedOptions.map(com.yawave.app.ui.i18n.RuStrings::formatDownloadSpeedLimit)
        assertEquals("Без ограничений", labels.last())
        var selected by mutableStateOf(0)
        // Width 480dp: 1-line title (24dp) + 2dp + 1-line desc (18dp) + 8dp spacing = 52dp top of 24dp track (center y = 64f)
        val scene = ImageComposeScene(width = 480, height = 140, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                SettingSteppedSlider(
                    title = "Ограничение скорости загрузки",
                    description = "Максимальная скорость",
                    options = labels,
                    selectedIndex = selected,
                    onSelect = { selected = it },
                )
            }
        }
        try {
            scene.render(0L)
            // Tap near right end of track (x = 472f, y = 64f) -> should pick lastIndex (5 = Без ограничений)
            scene.sendPointerEvent(PointerEventType.Press, Offset(472f, 64f), timeMillis = 10L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(472f, 64f), timeMillis = 20L)
            scene.render(30_000_000L)
            assertEquals(5, selected)

            // Drag back to left end (x = 8f, y = 64f) -> should pick 0
            scene.sendPointerEvent(PointerEventType.Press, Offset(472f, 64f), timeMillis = 100L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(240f, 64f), timeMillis = 120L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(8f, 64f), timeMillis = 140L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(8f, 64f), timeMillis = 160L)
            scene.render(200_000_000L)
            assertEquals(0, selected)
        } finally {
            scene.close()
        }
    }

    @Test
    fun settingsPageListWidthIsCappedAt482DpOnWideViewport() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val uiState = AppUiState(
            route = AppRoute.Settings,
            canBack = true,
            darkTheme = true,
            crossfade = true,
            crossfadeSecs = 5,
            eq = AudioEqSettings(enabled = true),
            accountLogin = "testuser",
        )

        val scene = ImageComposeScene(width = 1280, height = 900, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    SettingsPage(
                        state = uiState,
                        store = store,
                        narrow = false,
                        onLogout = {},
                    )
                }
            }
        }
        try {
            val img = scene.render()
            val bitmap = img.toBitmap()
            // Settings list starts at x=24dp and is capped at 482dp (right edge = 506px).
            // Verify no content (switches, arrows, sliders) is drawn past x=520px.
            var nonTransparentPixelsPastCap = 0
            for (y in 100 until 850 step 4) {
                for (x in 520 until 1260 step 4) {
                    val alpha = (bitmap.getColor(x, y) ushr 24) and 0xFF
                    if (alpha > 0) nonTransparentPixelsPastCap++
                }
            }
            assertEquals(0, nonTransparentPixelsPastCap, "Settings content should be capped at 482dp width")
        } finally {
            scene.close()
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun soundSettingsModalHasNoDimmingBackdropWhileOtherModalsDim() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val baseState = AppUiState(
            route = AppRoute.Settings,
            darkTheme = true,
            eq = AudioEqSettings(enabled = true),
        )

        fun topLeftBackdropAlpha(modal: ActiveModal): Int {
            val scene = ImageComposeScene(width = 960, height = 720, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        ModalOverlay(
                            modal = modal,
                            state = baseState.copy(activeModal = modal),
                            store = store,
                            onLogout = {},
                        )
                    }
                }
            }
            return try {
                val bitmap = scene.render().toBitmap()
                (bitmap.getColor(10, 10) ushr 24) and 0xFF
            } finally {
                scene.close()
            }
        }

        assertEquals(0, topLeftBackdropAlpha(ActiveModal.SoundSettings), "Equalizer/SoundSettings must not dim the backdrop")
        assertTrue(topLeftBackdropAlpha(ActiveModal.Shortcuts) > 0, "Regular modals should still dim the backdrop")

        scope.cancel()
        api.close()
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun appShellCapturesReboundHotkeyViaRealKeyEventsAndExecutesNewBinding() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val scene = ImageComposeScene(width = 960, height = 720, density = Density(1f)) {
            val st by store.state.collectAsState()
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    AppShell(
                        state = st,
                        store = store,
                        onLogout = {},
                        pageContent = {},
                        modalOverlay = { modal, onLogout ->
                            ModalOverlay(
                                modal = modal,
                                state = st,
                                store = store,
                                onLogout = onLogout,
                            )
                        },
                    )
                }
            }
        }
        try {
            scene.render()

            // Open Shortcuts modal and begin capturing ToggleMute
            store.openModal(ActiveModal.Shortcuts)
            store.startHotkeyCapture(HotkeyAction.ToggleMute, 0)
            scene.render()

            // Press K -> should rebind ToggleMute from M to KeyK
            scene.sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyUp))
            scene.render()

            assertNull(store.state.value.capturingHotkey, "Capture should finish after pressing K")
            assertEquals(listOf("KeyK"), store.state.value.hotkeys[HotkeyAction.ToggleMute])

            // Start capture again, press Escape -> cancels capture without closing modal
            store.startHotkeyCapture(HotkeyAction.ToggleMute, 0)
            scene.render()
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            scene.render()
            assertNull(store.state.value.capturingHotkey, "Escape should cancel capture")
            assertEquals(ActiveModal.Shortcuts, store.state.value.activeModal, "First Escape should keep Shortcuts modal open")

            // Press Escape again -> closes modal
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            scene.render()
            assertNull(store.state.value.activeModal, "Second Escape should close Shortcuts modal")

            // Old key M should no longer toggle mute
            assertFalse(store.state.value.player.muted)
            scene.sendKeyEvent(KeyEvent(Key.M, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.M, KeyEventType.KeyUp))
            scene.render()
            assertFalse(store.state.value.player.muted, "Old key M must not trigger mute after rebind")

            // New key K should toggle mute
            scene.sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyUp))
            scene.render()
            assertTrue(store.state.value.player.muted, "Rebound key K must trigger ToggleMute")
        } finally {
            scene.close()
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun settingsDetailPagesRenderCleanlyAcrossAllSectionsAndLanguages() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val baseState = AppUiState(
            route = AppRoute.Settings,
            canBack = true,
            darkTheme = true,
            crossfade = true,
            crossfadeSecs = 5,
            djMix = true,
            trackColorAccent = true,
            accentColorHex = "#8B62F7",
            playerBlurredBg = true,
            playerBeatPulse = true,
            playerCoverShake = false,
            playerPulseSharpness = 25,
            waveLiveAura = true,
            waveAuraPulse = true,
            waveVideoClips = true,
            waveTrackCover = true,
            sloplessEnabled = true,
            sloplessMode = SloplessMode.Balanced,
            sloplessArtistThreshold = 10,
            uncensoredTracks = true,
        )

        for (section in SettingsSection.entries) {
            for (lang in listOf("ru", "en")) {
                for (dark in listOf(true, false)) {
                    val scene = ImageComposeScene(width = 1024, height = 800, density = Density(1f)) {
                        YaWaveTheme(dark = dark) {
                            CompositionLocalProvider(
                                LocalSpriteSheet provides sprite,
                                com.yawave.app.ui.i18n.LocalStrings provides com.yawave.app.ui.i18n.stringsForLang(lang),
                            ) {
                                SettingsDetailPage(
                                    section = section,
                                    state = baseState.copy(
                                        route = AppRoute.SettingsDetail(section),
                                        darkTheme = dark,
                                        lang = lang,
                                    ),
                                    store = store,
                                    narrow = false,
                                )
                            }
                        }
                    }
                    try {
                        val img = scene.render()
                        assertEquals(1024, img.width)
                        assertEquals(800, img.height)
                        if (section == SettingsSection.Slopless) {
                            val expectedStrings = com.yawave.app.ui.i18n.stringsForLang(lang)
                            val texts = collectSemanticsTexts(scene)
                            assertTrue(
                                expectedStrings.settingsSloplessHideFromLists in texts,
                                "Slopless section should render hide-from-lists toggle ($lang)",
                            )
                        }
                    } finally {
                        scene.close()
                    }
                }
            }
        }

        // Verify navigation into SettingsDetail and back to Settings
        store.navigate(AppRoute.Settings)
        store.navigate(AppRoute.SettingsDetail(SettingsSection.Appearance))
        assertEquals(AppRoute.SettingsDetail(SettingsSection.Appearance), store.state.value.route)
        assertTrue(store.state.value.canBack)
        store.back()
        assertEquals(AppRoute.Settings, store.state.value.route)

        // Verify UI state setters & mutual exclusions
        store.setMaxParallelDownloads(4)
        assertEquals(4, store.state.value.maxParallelDownloads)
        store.setMaxParallelDownloads(99)
        assertEquals(4, store.state.value.maxParallelDownloads)
        store.setMaxParallelDownloads(-3)
        assertEquals(2, store.state.value.maxParallelDownloads)
        assertEquals(0, resolveParallelDownloadsIndex(1))
        assertEquals(1, resolveParallelDownloadsIndex(0))
        assertEquals(3, resolveParallelDownloadsIndex(99))

        store.setCrossfade(true)
        assertTrue(store.state.value.crossfade)
        assertFalse(store.state.value.djMix)
        store.setDjMix(true)
        assertTrue(store.state.value.djMix)
        assertFalse(store.state.value.crossfade)
        store.setCrossfade(true)
        assertTrue(store.state.value.crossfade)
        assertFalse(store.state.value.djMix)

        store.setTrackColorAccent(true)
        assertTrue(store.state.value.trackColorAccent)
        store.setAccentColorHex("#7c4dff")
        assertEquals("#7C4DFF", store.state.value.accentColorHex)
        assertFalse(store.state.value.trackColorAccent)

        store.setPlayerPulseSharpness(120)
        assertEquals(100, store.state.value.playerPulseSharpness)

        store.setSloplessEnabled(true)
        store.setSloplessBlockEnabled(true)
        store.setSloplessHideFromLists(true)
        assertTrue(store.state.value.sloplessBlockEnabled)
        assertTrue(store.state.value.sloplessHideFromLists)
        store.setSloplessHideFromLists(false)
        assertFalse(store.state.value.sloplessHideFromLists)
        store.setSloplessHideFromLists(true)
        store.setSloplessEnabled(false)
        assertFalse(store.state.value.sloplessBlockEnabled)
        assertFalse(store.state.value.sloplessHideFromLists)
        store.setSloplessHideFromLists(true)
        assertFalse(store.state.value.sloplessHideFromLists)

        store.setWaveLiveAura(true)
        assertFalse(store.state.value.waveLiveAura, "Wave aura has been removed from the Wave screen")
        store.setWaveAuraPulse(true)
        assertTrue(store.state.value.waveAuraPulse)
        store.setWaveVideoClips(true)
        assertTrue(store.state.value.waveVideoClips)
        assertTrue(store.state.value.waveAuraPulse, "Wave beat pulse must stay enabled alongside video clips")
        store.setWaveTrackCover(true)
        assertTrue(store.state.value.waveTrackCover)
        assertTrue(store.state.value.waveAuraPulse, "Wave beat pulse must stay enabled alongside track cover")
        store.setWaveAuraPulse(false)
        assertFalse(store.state.value.waveAuraPulse)
        store.setWaveAuraPulse(true)
        assertTrue(store.state.value.waveAuraPulse, "Wave beat pulse can be re-enabled while media backdrops are active")
        store.setWaveVideoClips(false)
        store.setWaveTrackCover(false)

        store.setPlayerBeatPulse(true)
        store.setPlayerCoverShake(true)
        assertTrue(store.state.value.playerCoverShake)
        store.setPlayerBeatPulse(false)
        assertFalse(store.state.value.playerCoverShake)

        assertEquals(com.yawave.app.ui.state.DEFAULT_WAVE_FPS, store.state.value.waveFps)
        for (fps in com.yawave.app.ui.state.WAVE_FPS_OPTIONS) {
            store.setWaveFps(fps)
            assertEquals(fps, store.state.value.waveFps)
        }
        store.setWaveFps(77)
        assertEquals(com.yawave.app.ui.state.DEFAULT_WAVE_FPS, store.state.value.waveFps)
        assertEquals(
            com.yawave.app.ui.state.DEFAULT_WAVE_FPS,
            com.yawave.app.ui.state.PersistedSettings(waveFps = -5).normalized().waveFps,
        )
        assertEquals(
            com.yawave.app.ui.state.WAVE_FPS_VSYNC,
            com.yawave.app.ui.state.PersistedSettings(waveFps = 0).normalized().waveFps,
        )

        store.setSloplessMode(SloplessMode.Paranoid)
        assertEquals(SloplessMode.Paranoid, store.state.value.sloplessMode)
        store.setSloplessArtistThreshold(25)
        assertEquals(25, store.state.value.sloplessArtistThreshold)

        store.setUncensoredTracks(true)
        assertTrue(store.state.value.uncensoredTracks)
        store.setUncensoredTracks(false)
        assertFalse(store.state.value.uncensoredTracks)

        // Verify FckCensor list_v2 parsing & URL resolution
        val parsedCensor = com.yawave.app.network.FckCensorService.parseListV2(
            """{"sources":[{"supportedVersions":">=2.0.0","tracks":{"101":{"title":"Uncensored"}},"tracksStorages":[{"urlTemplate":"https://cdn.example.com/%%.mp3","trackIds":["101"]}]}]}""",
        )
        assertEquals("https://cdn.example.com/101.mp3", com.yawave.app.network.FckCensorService.resolveAudioUrl("101", "https://cdn.example.com/%%.mp3"))
        assertTrue(parsedCensor.toString().isNotEmpty())

        // Verify local audio replacement + ZIP export/import roundtrip
        val tmpRoot = java.nio.file.Files.createTempDirectory("yawave-local-censor-test")
        try {
            val srcDir = tmpRoot.resolve("src")
            val dstDir = tmpRoot.resolve("dst")
            val sampleMp3 = tmpRoot.resolve("sample.mp3")
            val zipFile = tmpRoot.resolve("fckcensor-local.zip")
            java.nio.file.Files.write(sampleMp3, byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00))

            assertTrue(com.yawave.app.network.LocalAudioReplacements.replaceTrackAudioIn(srcDir, "777", sampleMp3).isSuccess)
            assertTrue(com.yawave.app.network.LocalAudioReplacements.hasAnyLocalReplacementsIn(srcDir))

            val exported = com.yawave.app.network.LocalAudioReplacements.exportLocalZipFrom(srcDir, zipFile).getOrThrow()
            assertEquals(1, exported.tracks)

            val imported = com.yawave.app.network.LocalAudioReplacements.importLocalZipInto(dstDir, zipFile).getOrThrow()
            assertEquals(1, imported.tracks)
            assertTrue(java.nio.file.Files.isRegularFile(dstDir.resolve("tracks").resolve("777.mp3")))

            assertTrue(com.yawave.app.network.LocalAudioReplacements.removeLocalAudioIn(dstDir, "777").getOrThrow())
            assertFalse(com.yawave.app.network.LocalAudioReplacements.hasAnyLocalReplacementsIn(dstDir))
        } finally {
            tmpRoot.toFile().deleteRecursively()
        }

        // Verify two-step back from Search: first clears query to Search home, second returns to previous route
        store.navigate(AppRoute.Wave)
        store.navigate(AppRoute.Search)
        store.updateSearchQuery("queen")
        assertEquals("queen", store.state.value.search.query)
        store.back()
        assertEquals(AppRoute.Search, store.state.value.route)
        assertEquals("", store.state.value.search.query)
        store.back()
        assertEquals(AppRoute.Wave, store.state.value.route)

        // Also verify returning back from a sub-page into Search clears the query
        store.navigate(AppRoute.Search)
        store.updateSearchQuery("muse")
        store.navigate(AppRoute.Artist("123"))
        store.back()
        assertEquals(AppRoute.Search, store.state.value.route)
        assertEquals("", store.state.value.search.query)

        // Verify Network 451 bypass modes (built-in vs custom HTTPS proxy) & token redaction
        store.setBypass451(true)
        assertTrue(store.state.value.bypass451)
        assertEquals(com.yawave.app.network.YaMusicApi.BYPASS_451_PROXY_URL, api.effectiveApiBase)
        store.setBypass451CustomUrl("https://my-proxy.example.com/ym-api/")
        assertEquals(com.yawave.app.ui.state.Bypass451Mode.Custom, store.state.value.bypass451Mode)
        assertEquals("https://my-proxy.example.com/ym-api", store.state.value.bypass451CustomUrl)
        assertEquals("https://my-proxy.example.com/ym-api", api.effectiveApiBase)
        store.setBypass451Mode(com.yawave.app.ui.state.Bypass451Mode.BuiltIn)
        assertEquals(com.yawave.app.network.YaMusicApi.BYPASS_451_PROXY_URL, api.effectiveApiBase)
        store.setBypass451(false)
        assertEquals(com.yawave.app.network.YaMusicApi.API_BASE, api.effectiveApiBase)
        assertEquals(
            "Authorization: OAuth <redacted>",
            com.yawave.app.network.ErrorLogStorage.sanitize("Authorization: OAuth y0_secretToken123"),
        )

        scope.cancel()
        api.close()
    }

    @Test
    fun mobileMyArtistsPageRendersTopFiveAndRemainingWithoutCrash() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val tops = (1..6).map { i ->
            com.yawave.app.network.model.TopArtist(
                artist = com.yawave.app.network.model.Artist(id = "top_$i", name = "Top Artist $i"),
                seconds = i * 3600L,
                position = i,
                progress = when (i) {
                    1 -> "same"
                    2 -> "up"
                    3 -> "down"
                    else -> "new"
                },
            )
        }
        val liked = listOf(
            com.yawave.app.network.model.Artist(id = "top_1", name = "Top Artist 1"),
            com.yawave.app.network.model.Artist(id = "liked_1", name = "Liked Artist 1"),
            com.yawave.app.network.model.Artist(id = "liked_2", name = "Liked Artist 2"),
        )
        val cases = listOf(
            // Mobile with top 5 + remaining
            Triple(
                AppUiState(
                    route = AppRoute.Artists,
                    collection = com.yawave.app.ui.state.CollectionUiState(
                        data = com.yawave.app.network.model.UserCollection(topArtists = tops),
                    ),
                    myArtists = com.yawave.app.ui.state.MyArtistsUiState(artists = liked),
                ),
                true,
                390 to 844,
            ),
            // Mobile with top 5 loaded while liked artists are still loading
            Triple(
                AppUiState(
                    route = AppRoute.Artists,
                    collection = com.yawave.app.ui.state.CollectionUiState(
                        data = com.yawave.app.network.model.UserCollection(topArtists = tops),
                    ),
                    myArtists = com.yawave.app.ui.state.MyArtistsUiState(loading = true),
                ),
                true,
                390 to 844,
            ),
            // Mobile with empty topArtists and non-empty likedArtists
            Triple(
                AppUiState(
                    route = AppRoute.Artists,
                    myArtists = com.yawave.app.ui.state.MyArtistsUiState(artists = liked),
                ),
                true,
                390 to 844,
            ),
            // Desktop layout preserved
            Triple(
                AppUiState(
                    route = AppRoute.Artists,
                    collection = com.yawave.app.ui.state.CollectionUiState(
                        data = com.yawave.app.network.model.UserCollection(topArtists = tops),
                    ),
                    myArtists = com.yawave.app.ui.state.MyArtistsUiState(artists = liked),
                ),
                false,
                1280 to 800,
            ),
        )
        for ((uiState, narrow, dims) in cases) {
            val scene = ImageComposeScene(
                width = dims.first,
                height = dims.second,
                density = Density(1f),
            ) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    YaWaveTheme(dark = true) {
                        MyArtistsPage(state = uiState, store = store, narrow = narrow)
                    }
                }
            }
            try {
                scene.render()
            } finally {
                scene.close()
            }
        }
        scope.cancel()
        api.close()
    }

    @Test
    fun djMixSettingsStudioRendersV1AndV2AndTransitionsState() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val demoPlan = AutoDjPlanner.plan(
            currentProfile = TrackAudioProfile.demoProfile(outgoing = true),
            nextProfile = TrackAudioProfile.demoProfile(outgoing = false),
            settings = DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto),
        )

        val variants = listOf(
            Triple(DjMixSettings(engineVersion = DjEngineVersion.V1), false, null),
            Triple(
                DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    v2Mode = DjV2Mode.Auto,
                    autoScope = DjAutoScope.CustomWindow,
                    autoAllowMidTrackOut = true,
                    autoAllowMidTrackIn = true,
                    mixOnManualSkip = true,
                ),
                false,
                demoPlan,
            ),
            Triple(
                DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    v2Mode = DjV2Mode.Auto,
                    autoScope = DjAutoScope.ClubSet,
                ),
                true,
                null,
            ),
            Triple(
                DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2, DjV2Mode.Manual).copy(
                    mixOutMode = DjMixOutMode.Percent,
                    mixOutPercent = 0.65f,
                    mixInMode = DjMixInMode.SmartPhrase,
                    mixInPhraseTarget = DjInPhraseTarget.FirstDrop,
                ),
                false,
                null,
            ),
            Triple(
                DjMixSettings.forPreset(DjPreset.DnB, DjEngineVersion.V2, DjV2Mode.Manual).copy(
                    mixOutMode = DjMixOutMode.SmartPhrase,
                    mixOutPhraseZone = DjPhraseZone.Mid,
                    mixInMode = DjMixInMode.Percent,
                    mixInPercent = 0.28f,
                ),
                true,
                null,
            ),
            Triple(
                DjMixSettings.forPreset(DjPreset.Vinyl, DjEngineVersion.V2, DjV2Mode.Manual).copy(
                    mixOutMode = DjMixOutMode.Timestamp,
                    mixOutTimestampSec = 95f,
                    mixInMode = DjMixInMode.Timestamp,
                    mixInTimestampSec = 30f,
                ),
                true,
                null,
            ),
        )

        for ((djSettings, narrow, activePlan) in variants) {
            val dims = if (narrow) 390 to 844 else 1024 to 800
            for (lang in listOf("ru", "en")) {
                for (dark in listOf(true, false)) {
                    val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                        YaWaveTheme(dark = dark) {
                            CompositionLocalProvider(
                                LocalSpriteSheet provides sprite,
                                com.yawave.app.ui.i18n.LocalStrings provides com.yawave.app.ui.i18n.stringsForLang(lang),
                            ) {
                                SettingsDetailPage(
                                    section = SettingsSection.DjMix,
                                    state = AppUiState(
                                        route = AppRoute.SettingsDetail(SettingsSection.DjMix),
                                        canBack = true,
                                        darkTheme = dark,
                                        lang = lang,
                                        djMix = true,
                                        djSettings = djSettings,
                                        activeDjPlan = activePlan,
                                        djAnalysisInProgress = activePlan == null && djSettings.v2Mode == DjV2Mode.Auto,
                                    ),
                                    store = store,
                                    narrow = narrow,
                                )
                            }
                        }
                    }
                    try {
                        val img = scene.render()
                        assertEquals(dims.first, img.width)
                        assertEquals(dims.second, img.height)
                    } finally {
                        scene.close()
                    }
                }
            }
        }

        // Verify engine version switching (V1 <-> V2)
        store.setDjEngineVersion(DjEngineVersion.V2)
        assertEquals(DjEngineVersion.V2, store.state.value.djSettings.engineVersion)
        store.setDjEngineVersion(DjEngineVersion.V1)
        assertEquals(DjEngineVersion.V1, store.state.value.djSettings.engineVersion)
        store.setDjEngineVersion(DjEngineVersion.V2)
        assertEquals(DjEngineVersion.V2, store.state.value.djSettings.engineVersion)

        // Verify V2 mode switching (Auto <-> Manual)
        store.setDjV2Mode(DjV2Mode.Manual)
        assertEquals(DjV2Mode.Manual, store.state.value.djSettings.v2Mode)
        store.setDjV2Mode(DjV2Mode.Auto)
        assertEquals(DjV2Mode.Auto, store.state.value.djSettings.v2Mode)

        // Verify status formatting for Off, V1, V2 Auto, and V2 Manual
        val enStrings = com.yawave.app.ui.i18n.stringsForLang("en")
        assertEquals(enStrings.settingsDjStatusOff, formatDjSettingsStatus(AppUiState(djMix = false), enStrings))
        assertEquals(
            enStrings.settingsDjStatusV1,
            formatDjSettingsStatus(AppUiState(djMix = true, djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1)), enStrings),
        )
        assertEquals(
            "Auto v2 (Club set)",
            formatDjSettingsStatus(
                AppUiState(
                    djMix = true,
                    djSettings = DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto, autoScope = DjAutoScope.ClubSet),
                ),
                enStrings,
            ),
        )
        assertTrue(
            formatDjSettingsStatus(
                AppUiState(
                    djMix = true,
                    djSettings = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2, DjV2Mode.Manual),
                ),
                enStrings,
            ).startsWith("Club ("),
        )

        // Verify preset selection updates settings
        store.applyDjPreset(DjPreset.DnB)
        assertEquals(DjPreset.DnB, store.state.value.djSettings.preset)
        assertEquals(DjTransitionStyle.DropSlam, store.state.value.djSettings.transitionStyle)
        assertEquals(8f, store.state.value.djSettings.durationSec)

        // Verify tweaking a slider/control switches preset to Custom
        store.updateDjSettings(debounced = false) { cur ->
            cur.copy(durationSec = 18f, preset = DjPreset.Custom)
        }
        assertEquals(DjPreset.Custom, store.state.value.djSettings.preset)
        assertEquals(18f, store.state.value.djSettings.durationSec)

        // Verify reset restores defaults
        store.resetDjSettings()
        assertEquals(DjPreset.Club, store.state.value.djSettings.preset)

        // Verify track-colored Mix Map + TransitionVisualizer render cleanly in dark and light themes
        val trackA = com.yawave.app.network.model.Track(
            id = demoPlan.currentTrackId,
            title = "Red Track",
            artists = "Artist A",
            durationMs = 200_000L,
            color = com.yawave.app.network.model.RgbColor(220, 45, 75),
        )
        val trackB = com.yawave.app.network.model.Track(
            id = demoPlan.nextTrackId,
            title = "Blue Track",
            artists = "Artist B",
            durationMs = 210_000L,
            color = com.yawave.app.network.model.RgbColor(35, 130, 240),
        )
        val coloredQueue = com.yawave.app.ui.state.PlayerUiState(
            queue = listOf(trackA, trackB),
            index = 0,
            isPlaying = true,
            positionSec = 60f,
        )
        for (dark in listOf(true, false)) {
            val scene = ImageComposeScene(width = 1024, height = 800, density = Density(1f)) {
                YaWaveTheme(dark = dark) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        SettingsDetailPage(
                            section = SettingsSection.DjMix,
                            state = AppUiState(
                                route = AppRoute.SettingsDetail(SettingsSection.DjMix),
                                canBack = true,
                                darkTheme = dark,
                                djMix = true,
                                djSettings = DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto),
                                activeDjPlan = demoPlan,
                                player = coloredQueue,
                            ),
                            store = store,
                            narrow = false,
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(1024, img.width)
                assertEquals(800, img.height)
            } finally {
                scene.close()
            }
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun offlineRoomSettingsDetailAndSyncRoomScreenRenderInEnabledAndDisabledStates() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val states = listOf(
            AppUiState(
                route = AppRoute.SettingsDetail(SettingsSection.OfflineRoom),
                canBack = true,
                darkTheme = true,
                offlineRoomEnabled = false,
            ) to (1024 to 768),
            AppUiState(
                route = AppRoute.SettingsDetail(SettingsSection.OfflineRoom),
                canBack = true,
                darkTheme = false,
                offlineRoomEnabled = true,
                offlineRoomTransportMode = com.yawave.app.sync.protocol.OfflineRoomTransportMode.WIFI,
                offlineRoomGuestPermissions = com.yawave.app.sync.protocol.GuestPlaybackPermissions(
                    pausePlay = com.yawave.app.sync.protocol.GuestPermissionMode.ALLOW,
                    seek = com.yawave.app.sync.protocol.GuestPermissionMode.ASK,
                    skip = com.yawave.app.sync.protocol.GuestPermissionMode.DENY,
                    queue = com.yawave.app.sync.protocol.GuestPermissionMode.ASK,
                ),
                offlineRoomBluetoothOffsetMs = 40L,
            ) to (390 to 844),
        )

        // Verify SettingsPage renders Offline Room row without throwing
        run {
            val scene = ImageComposeScene(width = 1024, height = 768, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        SettingsPage(
                            state = AppUiState(route = AppRoute.Settings, canBack = true, darkTheme = true),
                            store = store,
                            narrow = false,
                            onLogout = {},
                        )
                    }
                }
            }
            try {
                scene.render()
                val texts = collectSemanticsTexts(scene)
                assertTrue(texts.contains("Комнаты"), "Expected Rooms row in SettingsPage")
            } finally {
                scene.close()
            }
        }

        for ((uiState, dims) in states) {
            val narrow = dims.first < 600
            val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                YaWaveTheme(dark = uiState.darkTheme) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        SettingsDetailPage(
                            section = SettingsSection.OfflineRoom,
                            state = uiState,
                            store = store,
                            narrow = narrow,
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(dims.first, img.width)
                assertEquals(dims.second, img.height)
                if (uiState.offlineRoomEnabled) {
                    val texts = collectSemanticsTexts(scene)
                    assertTrue(
                        texts.contains("Создать комнату"),
                        "Expected inline 'Создать комнату' button inside Offline Room settings",
                    )
                    assertTrue(
                        texts.contains("Подключиться"),
                        "Expected inline 'Подключиться' button inside Offline Room settings",
                    )
                    assertFalse(
                        texts.contains("Создать комнату (Хост)"),
                        "Old 'Создать комнату (Хост)' card must be replaced with a simple button",
                    )
                    assertFalse(
                        texts.contains("Подключиться (Гость)"),
                        "Old 'Подключиться (Гость)' card must be replaced with a join overlay button",
                    )
                    assertFalse(
                        texts.contains("Открыть комнату"),
                        "Nested 'Открыть комнату' entry must be removed from Rooms settings",
                    )
                    assertFalse(
                        texts.contains("Открыть настройки"),
                        "Redundant 'Открыть настройки' button must not appear inside Offline Room settings",
                    )
                }
            } finally {
                scene.close()
            }
        }

        // Render OfflineRoomJoin modal overlay on both desktop and mobile
        for ((dims, mobile) in listOf((1024 to 768) to false, (390 to 844) to true)) {
            store.setOfflineRoomEnabled(true)
            store.openModal(com.yawave.app.ui.state.ActiveModal.OfflineRoomJoin)
            val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        com.yawave.app.ui.shell.LocalIsMobileLayout provides mobile,
                    ) {
                        ModalOverlay(
                            modal = com.yawave.app.ui.state.ActiveModal.OfflineRoomJoin,
                            state = store.state.value,
                            store = store,
                            onLogout = {},
                        )
                    }
                }
            }
            try {
                scene.render()
                val texts = collectSemanticsTexts(scene)
                assertTrue(
                    texts.contains("Подключиться к комнате"),
                    "Expected join overlay title (mobile=$mobile)",
                )
                assertTrue(
                    texts.contains("Доступные комнаты в сети"),
                    "Expected nearby rooms section in join overlay (mobile=$mobile)",
                )
                assertTrue(
                    texts.contains("По ссылке-приглашению"),
                    "Expected invite link section in join overlay (mobile=$mobile)",
                )
                assertTrue(
                    texts.contains("Или вручную (IP:порт и токен)"),
                    "Expected manual IP:port/token section in join overlay (mobile=$mobile)",
                )
            } finally {
                scene.close()
                store.closeModal()
            }
        }

        // Render HostQrInviteCard with 6-digit PIN on desktop and mobile
        for ((dims, mobile) in listOf((1024 to 768) to false, (390 to 844) to true)) {
            val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        com.yawave.app.ui.shell.LocalIsMobileLayout provides mobile,
                    ) {
                        com.yawave.app.sync.ui.HostQrInviteCard(
                            inviteUri = "yawave-sync://v1?room=test&ip=192.168.1.10&port=41731&token=abc",
                            wifiQrPayload = null,
                            roomPin = "007419",
                            onCopyPin = {},
                            onCopyLink = {},
                        )
                    }
                }
            }
            try {
                scene.render()
                val texts = collectSemanticsTexts(scene)
                assertTrue(
                    texts.contains("Пин-код для входа"),
                    "Expected PIN label in HostQrInviteCard (mobile=$mobile)",
                )
                assertTrue(
                    texts.contains("007 419"),
                    "Expected formatted PIN in HostQrInviteCard (mobile=$mobile)",
                )
                assertTrue(
                    texts.contains("Копировать"),
                    "Expected copy PIN button in HostQrInviteCard (mobile=$mobile)",
                )
            } finally {
                scene.close()
            }
        }

        // Render SyncRoomScreen in disabled guard and enabled idle states
        for (enabled in listOf(false, true)) {
            store.setOfflineRoomEnabled(enabled)
            val scene = ImageComposeScene(width = 1024, height = 768, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        com.yawave.app.sync.ui.SyncRoomScreen(
                            store = store,
                            onBack = {},
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(1024, img.width)
                assertEquals(768, img.height)
            } finally {
                scene.close()
            }
        }

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun settingsHierarchyMovesPlaybackAndSystemItemsOutOfRoot() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val ruStrings = com.yawave.app.ui.i18n.stringsForLang("ru")

        // 1. Root SettingsPage groups all top-level navigation cleanly with zero orphan toggles
        val rootScene = ImageComposeScene(width = 1024, height = 1600, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsPage(
                        state = AppUiState(route = AppRoute.Settings, lang = "ru"),
                        store = store,
                        narrow = false,
                        onLogout = {},
                    )
                }
            }
        }
        try {
            rootScene.render()
            val rootTexts = collectSemanticsTexts(rootScene)
            assertTrue(ruStrings.settingsGroupPlayback in rootTexts)
            assertTrue(ruStrings.settingsGroupInterface in rootTexts)
            assertTrue(ruStrings.settingsGroupDataSystem in rootTexts)
            assertTrue(ruStrings.settingsGroupAccount in rootTexts)
            assertTrue(ruStrings.settingsGeneralPlayback in rootTexts)
            assertTrue(ruStrings.settingsOfflineRoom in rootTexts)
            assertTrue(ruStrings.settingsAppearance in rootTexts)
            assertTrue(ruStrings.settingsSidebarSections in rootTexts)
            assertTrue(ruStrings.settingsNotifications in rootTexts)
            assertTrue(ruStrings.settingsStorage in rootTexts)
            assertTrue(ruStrings.settingsNetwork in rootTexts)
            assertTrue(ruStrings.settingsSystem in rootTexts)
            assertFalse(ruStrings.settingsAddToEnd in rootTexts, "Add to end should live inside General & playback")
            assertFalse(ruStrings.settingsDjMix in rootTexts, "DJ Mix should live inside General & playback")
            assertFalse(ruStrings.settingsSlopless in rootTexts, "Slopless should live inside General & playback")
            assertFalse(ruStrings.settingsCensorship in rootTexts, "Censorship should live inside General & playback")
            assertFalse(ruStrings.settingsInterfaceLanguage in rootTexts, "Language should live inside System")
            assertFalse(ruStrings.settingsAutostart in rootTexts, "Autostart should live inside System")
            assertFalse(ruStrings.settingsRunInBackground in rootTexts, "Run in background should live inside System")

            // Click storage row on root to navigate to dedicated Storage settings screen
            val storageNode = findSemanticsNodeByText(rootScene, ruStrings.settingsStorage)
            assertTrue(storageNode != null, "Expected storage row semantics node on root")
            val storageCenter = storageNode.boundsInRoot.center
            rootScene.sendPointerEvent(PointerEventType.Press, storageCenter)
            rootScene.sendPointerEvent(PointerEventType.Release, storageCenter)
            rootScene.render(nanoTime = 100_000_000L)

            assertEquals(
                AppRoute.SettingsDetail(SettingsSection.Storage),
                store.state.value.route,
                "Clicking Storage row on root should navigate to SettingsSection.Storage",
            )
        } finally {
            rootScene.close()
        }

        // 2. GeneralPlayback contains Normalize, DJ Mix, Pro DJ Studio, Add to end, Slopless, and Censorship
        val generalScene = ImageComposeScene(width = 1024, height = 1400, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.GeneralPlayback,
                        state = AppUiState(route = AppRoute.SettingsDetail(SettingsSection.GeneralPlayback), lang = "ru"),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            generalScene.render()
            val generalTexts = collectSemanticsTexts(generalScene)
            assertTrue(ruStrings.settingsNormalizeVolume in generalTexts)
            assertTrue(ruStrings.settingsDjMix in generalTexts)
            assertTrue(ruStrings.settingsDjOpenStudio in generalTexts)
            assertTrue(ruStrings.settingsAddToEnd in generalTexts)
            assertTrue(ruStrings.settingsSlopless in generalTexts)
            assertTrue(ruStrings.settingsCensorship in generalTexts)
        } finally {
            generalScene.close()
        }

        // 3. System contains Language, Light mode, Auto Game Mode, Autostart, Run in background, and Error logs (no Network/Storage)
        val systemScene = ImageComposeScene(width = 1024, height = 1400, density = Density(1f)) {
            val uiState by store.state.collectAsState()
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.System,
                        state = uiState.copy(route = AppRoute.SettingsDetail(SettingsSection.System)),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            systemScene.render()
            val initialTexts = collectSemanticsTexts(systemScene)
            assertTrue(ruStrings.settingsInterfaceLanguage in initialTexts)
            assertTrue(ruStrings.settingsLightMode in initialTexts)
            assertTrue(ruStrings.settingsAutoLightModeGameMode in initialTexts)
            assertTrue(ruStrings.settingsAutostart in initialTexts)
            assertTrue(ruStrings.settingsRunInBackground in initialTexts)
            assertTrue(ruStrings.settingsNetworkErrorLogs in initialTexts)
            assertTrue("Русский" in initialTexts)
            assertFalse("English" in initialTexts, "Language list should start collapsed")
            assertFalse(ruStrings.settingsNetwork in initialTexts, "Network should live on root under Data & system")
            assertFalse(ruStrings.settingsStorage in initialTexts, "Storage should live on root under Data & system")
            assertFalse(ruStrings.settingsAutoDownloadListened in initialTexts, "Storage controls should not live inside System")

            // Toggle Light mode and Auto-enable in Game Mode rows
            assertFalse(store.state.value.lightMode)
            val lightModeNode = findSemanticsNodeByText(systemScene, ruStrings.settingsLightMode)
            assertTrue(lightModeNode != null, "Expected light mode row semantics node")
            val lightModeCenter = lightModeNode.boundsInRoot.center
            systemScene.sendPointerEvent(PointerEventType.Press, lightModeCenter)
            systemScene.sendPointerEvent(PointerEventType.Release, lightModeCenter)
            systemScene.render(nanoTime = 100_000_000L)
            assertTrue(store.state.value.lightMode, "Light mode should toggle on")

            assertTrue(store.state.value.autoLightModeInGameMode)
            val autoGameModeNode = findSemanticsNodeByText(systemScene, ruStrings.settingsAutoLightModeGameMode)
            assertTrue(autoGameModeNode != null, "Expected auto game mode row semantics node")
            val autoGameModeCenter = autoGameModeNode.boundsInRoot.center
            systemScene.sendPointerEvent(PointerEventType.Press, autoGameModeCenter)
            systemScene.sendPointerEvent(PointerEventType.Release, autoGameModeCenter)
            systemScene.render(nanoTime = 200_000_000L)
            assertFalse(store.state.value.autoLightModeInGameMode, "Auto-enable in Game Mode should toggle off")

            // Click language row to expand vertical language list
            val langNode = findSemanticsNodeByText(systemScene, ruStrings.settingsInterfaceLanguage)
            assertTrue(langNode != null, "Expected language row semantics node")
            val langCenter = langNode.boundsInRoot.center
            systemScene.sendPointerEvent(PointerEventType.Press, langCenter)
            systemScene.sendPointerEvent(PointerEventType.Release, langCenter)
            systemScene.render(nanoTime = 900_000_000L)

            val expandedTexts = collectSemanticsTexts(systemScene)
            assertTrue("Русский" in expandedTexts)
            assertTrue("English" in expandedTexts, "Language list should show English after expanding")
        } finally {
            systemScene.close()
        }

        // 3b. Dedicated Storage settings screen renders segmented breakdown, cache/offline actions, and download settings
        val storageScene = ImageComposeScene(width = 1024, height = 1600, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.Storage,
                        state = AppUiState(
                            route = AppRoute.SettingsDetail(SettingsSection.Storage),
                            lang = "ru",
                            offlineSizeBytes = 120L * 1024L * 1024L,
                            storageBreakdown = AppStorageBreakdown(
                                audioBytes = 120L * 1024L * 1024L,
                                audioFileCount = 15,
                                photoBytes = 32L * 1024L * 1024L,
                                photoFileCount = 80,
                                textBytes = 4L * 1024L * 1024L,
                                textFileCount = 24,
                                aiModelBytes = 71L * 1024L * 1024L,
                                aiModelFileCount = 3,
                                otherBytes = 2L * 1024L * 1024L,
                                otherFileCount = 3,
                                scanned = true,
                                loading = false,
                            ),
                        ),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            storageScene.render()
            val storageTexts = collectSemanticsTexts(storageScene)
            assertTrue(ruStrings.settingsStorage in storageTexts)
            assertTrue(ruStrings.storageCategoryAudio in storageTexts)
            assertTrue(ruStrings.storageCategoryPhotos in storageTexts)
            assertTrue(ruStrings.storageCategoryText in storageTexts)
            assertTrue(ruStrings.storageCategoryAiModels in storageTexts)
            assertTrue(ruStrings.storageCategoryOther in storageTexts)
            assertTrue(ruStrings.storageClearCache in storageTexts)
            assertTrue(ruStrings.settingsAutoDownloadListened in storageTexts)
            assertTrue(ruStrings.offlineClearAll in storageTexts)
        } finally {
            storageScene.close()
        }

        // 4. Network contains offline/bypass451 settings and does NOT contain Storage or Error logs
        val networkScene = ImageComposeScene(width = 1024, height = 1200, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.Network,
                        state = AppUiState(route = AppRoute.SettingsDetail(SettingsSection.Network), lang = "ru"),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            networkScene.render()
            val networkTexts = collectSemanticsTexts(networkScene)
            assertTrue(ruStrings.settingsOfflineMode in networkTexts)
            assertTrue(ruStrings.settingsNetworkBypass451 in networkTexts)
            assertFalse(ruStrings.settingsStorage in networkTexts, "Storage should live on root under Data & system")
            assertFalse(ruStrings.settingsNetworkErrorLogs in networkTexts, "Error logs should live inside System")
        } finally {
            networkScene.close()
        }

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun onboardingOverlayOpensNestedSettingsInsideOverlayAndRendersWavePreview() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val ruStrings = com.yawave.app.ui.i18n.stringsForLang("ru")

        // Verify LocalInsideOnboarding keeps WaveAppearancePreview active even when showOnboarding is true
        assertFalse(
            isWaveAppearancePreviewActive(
                fullscreenOpen = false,
                showOnboarding = true,
                insideOnboarding = false,
                splashVisible = false,
            ),
        )
        assertTrue(
            isWaveAppearancePreviewActive(
                fullscreenOpen = false,
                showOnboarding = true,
                insideOnboarding = true,
                splashVisible = false,
            ),
        )
        assertFalse(
            isWaveAppearancePreviewActive(
                fullscreenOpen = true,
                showOnboarding = true,
                insideOnboarding = true,
                splashVisible = false,
            ),
        )

        assertEquals(AppRoute.Wave, store.state.value.route)

        val scene = ImageComposeScene(width = 1024, height = 820, density = Density(1f)) {
            val liveState by store.state.collectAsState()
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    OnboardingOverlay(
                        state = liveState.copy(
                            showOnboarding = true,
                            lang = "ru",
                        ),
                        store = store,
                    )
                }
            }
        }
        try {
            scene.render(nanoTime = 100_000_000L)
            val initialTexts = collectSemanticsTexts(scene)
            assertTrue(ruStrings.settingsDjOpenStudio in initialTexts, "Expected DJ studio row on GeneralPlayback step")

            // Click "Настроить DJ-студию" inside OnboardingOverlay
            val djRow = findSemanticsNodeByText(scene, ruStrings.settingsDjOpenStudio)
            assertTrue(djRow != null, "Expected settingsDjOpenStudio semantics node")
            val djCenter = djRow.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, djCenter)
            scene.sendPointerEvent(PointerEventType.Release, djCenter)
            scene.render(nanoTime = 400_000_000L)
            scene.render(nanoTime = 900_000_000L)
            scene.render(nanoTime = 1_100_000_000L)

            // Main app route behind onboarding must NOT have navigated away
            assertEquals(AppRoute.Wave, store.state.value.route)

            // DJ settings content should render inside OnboardingOverlay
            val djTexts = collectSemanticsTexts(scene)
            assertTrue(ruStrings.settingsMixTransitionAnimation in djTexts, "Expected DJ settings content inside onboarding")
            assertFalse(ruStrings.settingsDjOpenStudio in djTexts, "Expected GeneralPlayback content to be replaced by DjMix")

            // Click Back in footer to return to GeneralPlayback
            val backButton = findSemanticsNodeByText(scene, ruStrings.back)
            assertTrue(backButton != null, "Expected Back button while inside nested settings sub-screen")
            val backCenter = backButton.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, backCenter)
            scene.sendPointerEvent(PointerEventType.Release, backCenter)
            scene.render(nanoTime = 1_400_000_000L)
            scene.render(nanoTime = 1_900_000_000L)
            scene.render(nanoTime = 2_100_000_000L)

            val returnedTexts = collectSemanticsTexts(scene)
            assertTrue(ruStrings.settingsDjOpenStudio in returnedTexts, "Expected Back to return to GeneralPlayback")
            assertEquals(AppRoute.Wave, store.state.value.route)

            // Switch to Appearance step with showOnboarding = true and verify WaveAppearancePreview renders cleanly
            val appearancePill = findSemanticsNodeByText(scene, ruStrings.settingsAppearance)
            assertTrue(appearancePill != null, "Expected Appearance step pill")
            val appearanceCenter = appearancePill.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, appearanceCenter)
            scene.sendPointerEvent(PointerEventType.Release, appearanceCenter)
            scene.render(nanoTime = 2_200_000_000L)
            val appearanceImage = scene.render(nanoTime = 2_700_000_000L)
            assertEquals(1024, appearanceImage.width)
            assertEquals(820, appearanceImage.height)
            val appearanceTexts = collectSemanticsTexts(scene)
            assertTrue(ruStrings.settingsColorsGroup in appearanceTexts, "Expected Appearance settings content to render")
        } finally {
            scene.close()
        }

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun appearanceSettingsHidesDesktopPlayerTogglesOnMobileAndShowsWaveFps() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val ruStrings = com.yawave.app.ui.i18n.stringsForLang("ru")

        fun renderAppearanceTexts(isMobile: Boolean): List<String> {
            val scene = ImageComposeScene(width = if (isMobile) 420 else 1024, height = 2400, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                        com.yawave.app.ui.shell.LocalIsMobileLayout provides isMobile,
                    ) {
                        androidx.compose.foundation.layout.Column {
                            AppearanceSettingsContent(
                                state = AppUiState(
                                    route = AppRoute.SettingsDetail(SettingsSection.Appearance),
                                    playerBeatPulse = true,
                                    waveFps = 60,
                                ),
                                store = store,
                            )
                        }
                    }
                }
            }
            return try {
                scene.render(nanoTime = 0L).close()
                collectSemanticsTexts(scene)
            } finally {
                scene.close()
            }
        }

        val mobileTexts = renderAppearanceTexts(isMobile = true)
        assertFalse(ruStrings.settingsPlayerBlurredBg in mobileTexts, "Mobile appearance must hide blurred player background toggle")
        assertFalse(ruStrings.settingsPlayerCoverShake in mobileTexts, "Mobile appearance must hide cover shake toggle")
        assertTrue(ruStrings.settingsPlayerBeatPulse in mobileTexts, "Mobile appearance must keep beat pulse toggle")
        assertTrue(ruStrings.settingsWaveFps in mobileTexts, "Mobile appearance must show wave FPS selector")
        assertTrue(ruStrings.settingsWaveFpsVsync in mobileTexts, "Mobile appearance must show V-Sync option")

        val desktopTexts = renderAppearanceTexts(isMobile = false)
        assertTrue(ruStrings.settingsPlayerBlurredBg in desktopTexts, "Desktop appearance must show blurred player background toggle")
        assertTrue(ruStrings.settingsPlayerCoverShake in desktopTexts, "Desktop appearance must show cover shake toggle")
        assertTrue(ruStrings.settingsWaveFps in desktopTexts, "Desktop appearance must show wave FPS selector")

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun appearanceSettingsShowsCoverTransitionStyleOnlyForFluidGlassStage() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val ruStrings = com.yawave.app.ui.i18n.stringsForLang("ru")

        fun renderAppearanceTexts(stageStyle: com.yawave.app.ui.shell.v2.FullscreenV2StageStyle): List<String> {
            val scene = ImageComposeScene(width = 1024, height = 2400, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                        com.yawave.app.ui.shell.LocalIsMobileLayout provides false,
                    ) {
                        androidx.compose.foundation.layout.Column {
                            AppearanceSettingsContent(
                                state = AppUiState(
                                    route = AppRoute.SettingsDetail(SettingsSection.Appearance),
                                    devNewFullscreenPlayer = true,
                                    fullscreenV2Settings = com.yawave.app.ui.shell.v2.FullscreenV2Settings(
                                        stageStyle = stageStyle,
                                    ),
                                ),
                                store = store,
                            )
                        }
                    }
                }
            }
            return try {
                scene.render(nanoTime = 0L).close()
                collectSemanticsTexts(scene)
            } finally {
                scene.close()
            }
        }

        val fluidGlassTexts = renderAppearanceTexts(com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.FluidGlass)
        assertTrue(
            ruStrings.settingsCoverTransitionStyle in fluidGlassTexts,
            "FluidGlass stage must show cover transition style selector",
        )

        val cinematicTexts = renderAppearanceTexts(com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.Cinematic)
        assertFalse(
            ruStrings.settingsCoverTransitionStyle in cinematicTexts,
            "Cinematic stage must hide cover transition style selector",
        )

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun storageSafeModeCardOptInAutoDownloadsAndNetworkSharedIpWarningRender() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val ruStrings = com.yawave.app.ui.i18n.stringsForLang("ru")

        val storageScene = ImageComposeScene(width = 1024, height = 1800, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.Storage,
                        state = AppUiState(
                            route = AppRoute.SettingsDetail(SettingsSection.Storage),
                            lang = "ru",
                            uid = "42",
                            hasPlus = false,
                            autoDownloadListened = store.state.value.autoDownloadListened,
                        ),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            storageScene.render()
            val storageTexts = collectSemanticsTexts(storageScene)
            assertTrue(ruStrings.settingsFreeAccountSafeModeTitle in storageTexts)
            assertTrue(ruStrings.settingsFreeAccountSafeModeDesc in storageTexts)
            assertTrue(ruStrings.autoDownloadsFreeAccountWarning in storageTexts)

            val listenedNode = findSemanticsNodeByText(storageScene, ruStrings.settingsAutoDownloadListened)
            assertTrue(listenedNode != null, "Expected autoDownloadListened toggle node")
            assertFalse(store.state.value.autoDownloadListened)
            storageScene.sendPointerEvent(PointerEventType.Press, listenedNode.boundsInRoot.center)
            storageScene.sendPointerEvent(PointerEventType.Release, listenedNode.boundsInRoot.center)
            storageScene.render()
            assertTrue(store.state.value.autoDownloadListened, "Free account must be able to opt into autoDownloadListened")

            val likesNode = findSemanticsNodeByText(storageScene, ruStrings.settingsAutoLikedDownloads)
            assertTrue(likesNode != null, "Expected autoLikesEnabled toggle node")
            storageScene.sendPointerEvent(PointerEventType.Press, likesNode.boundsInRoot.center)
            storageScene.sendPointerEvent(PointerEventType.Release, likesNode.boundsInRoot.center)
            storageScene.render()
        } finally {
            storageScene.close()
        }

        val networkScene = ImageComposeScene(width = 1024, height = 1200, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    com.yawave.app.ui.i18n.LocalStrings provides ruStrings,
                ) {
                    SettingsDetailPage(
                        section = SettingsSection.Network,
                        state = AppUiState(
                            route = AppRoute.SettingsDetail(SettingsSection.Network),
                            lang = "ru",
                            bypass451 = true,
                            bypass451Mode = com.yawave.app.ui.state.Bypass451Mode.BuiltIn,
                        ),
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            networkScene.render()
            val networkTexts = collectSemanticsTexts(networkScene)
            assertTrue(ruStrings.settingsNetworkProxySharedIpWarning in networkTexts)
        } finally {
            networkScene.close()
        }

        store.release()
        scope.cancel()
        api.close()
    }

    @Test
    fun aiSettingsDetailPageRendersCleanlyInRuAndEn() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        for (lang in listOf("ru", "en")) {
            val strings = com.yawave.app.ui.i18n.stringsForLang(lang)
            for (dark in listOf(true, false)) {
                val scene = ImageComposeScene(width = 1024, height = 1600, density = Density(1f)) {
                    YaWaveTheme(dark = dark) {
                        CompositionLocalProvider(
                            LocalSpriteSheet provides sprite,
                            com.yawave.app.ui.i18n.LocalStrings provides strings,
                        ) {
                            SettingsDetailPage(
                                section = SettingsSection.Ai,
                                state = AppUiState(
                                    route = AppRoute.SettingsDetail(SettingsSection.Ai),
                                    darkTheme = dark,
                                    lang = lang,
                                    autoSyncLyrics = true,
                                    djAiAnalysisEnabled = true,
                                    karaokeDefaultVocalLevel = 0.25f,
                                ),
                                store = store,
                                narrow = false,
                            )
                        }
                    }
                }
                try {
                    val img = scene.render()
                    assertEquals(1024, img.width)
                    assertEquals(1600, img.height)
                    val texts = collectSemanticsTexts(scene)
                    assertTrue(strings.settingsAi in texts, "AI settings title missing ($lang)")
                    assertTrue(strings.aiSectionLyricsSync in texts, "AI lyrics sync section missing ($lang)")
                    assertTrue(strings.aiSectionDjMix in texts, "AI DJ Mix section missing ($lang)")
                    assertTrue(strings.aiSectionKaraoke in texts, "AI karaoke section missing ($lang)")
                    assertTrue(strings.aiSectionStorage in texts, "AI storage section missing ($lang)")
                } finally {
                    scene.close()
                }
            }
        }

        store.release()
        scope.cancel()
        api.close()
    }

    private fun findSemanticsNodeByText(scene: ImageComposeScene, target: String): SemanticsNode? {
        fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }
        return scene.semanticsOwners
            .asSequence()
            .flatMap { descendants(it.unmergedRootSemanticsNode) }
            .firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == target
            }
    }

    private fun collectSemanticsTexts(scene: ImageComposeScene): List<String> {
        fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }
        return scene.semanticsOwners
            .asSequence()
            .flatMap { descendants(it.unmergedRootSemanticsNode) }
            .mapNotNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            }
            .toList()
    }

    private fun org.jetbrains.skia.Image.toBitmap(): org.jetbrains.skia.Bitmap {
        val bitmap = org.jetbrains.skia.Bitmap()
        bitmap.allocN32Pixels(width, height)
        readPixels(bitmap)
        return bitmap
    }
}
