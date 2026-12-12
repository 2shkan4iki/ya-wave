package com.yawave.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.lyricsFor
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.screens.WavePage
import com.yawave.app.ui.screens.WaveTrackTitlePill
import com.yawave.app.ui.screens.doesWaveCapsuleTitleOverflow
import com.yawave.app.ui.screens.shortestWheelTarget
import com.yawave.app.ui.screens.wheelRetargetSpec
import com.yawave.app.ui.screens.wheelScrollDurationMs
import com.yawave.app.ui.shell.AppShell
import com.yawave.app.ui.shell.FullscreenPlayer
import com.yawave.app.ui.shell.MiniPlayer
import com.yawave.app.ui.shell.MobileNavbar
import com.yawave.app.ui.shell.TrackInfoSidePanel
import com.yawave.app.ui.shell.hasSyncedLyrics
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.NavDirection
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.TrackInfoPanelUiState
import com.yawave.app.ui.state.WaveUiState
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

@OptIn(ExperimentalComposeUiApi::class)
class AnimationsAndLyricsFixesTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(
            MockEngine {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    private fun sampleTrack(
        id: String = "t1",
        title: String = "Sample Song",
    ): Track = Track(
        id = id,
        title = title,
        artists = "Sample Artist",
        artistList = listOf(Named("a1", "Sample Artist")),
        durationMs = 200_000L,
        color = RgbColor(80, 140, 220),
    )

    @Test
    fun hasSyncedLyricsRejectsNullEmptyBlankAndUnsyncedText() {
        assertFalse(hasSyncedLyrics(null))
        assertFalse(hasSyncedLyrics(Lyrics()))
        assertFalse(hasSyncedLyrics(Lyrics(text = listOf("Unsynced line 1", "Unsynced line 2"))))
        assertFalse(hasSyncedLyrics(Lyrics(synced = listOf(SyncLine(0f, 5f, "   ")))))
        assertTrue(hasSyncedLyrics(Lyrics(synced = listOf(SyncLine(1.5f, 4.0f, "Hello synced")))))
    }

    @Test
    fun parseTrackMarksLyricsTrueOnlyForSyncedLyrics() {
        val unsyncedJson = Json.parseToJsonElement(
            """{"id":"10","title":"Plain","available":true,"lyricsInfo":{"hasAvailableSyncLyrics":false,"hasAvailableTextLyrics":true}}""",
        )
        val syncedJson = Json.parseToJsonElement(
            """{"id":"11","title":"Synced","available":true,"lyricsInfo":{"hasAvailableSyncLyrics":true,"hasAvailableTextLyrics":false}}""",
        )
        val unsyncedTrack = assertNotNull(JsonParsers.parseTrack(unsyncedJson))
        val syncedTrack = assertNotNull(JsonParsers.parseTrack(syncedJson))
        assertFalse(unsyncedTrack.lyrics)
        assertTrue(syncedTrack.lyrics)
    }

    @Test
    fun lyricsForFallsBackToLrclibWhenYandexHasNoSyncedLyricsAndNeverFetchesTextFormat() = runTest {
        var requestedTextFormat = false
        val client = HttpClient(
            MockEngine { req ->
                when {
                    req.url.encodedPath == "/tracks/88/lyrics" && req.url.parameters["format"] == "LRC" ->
                        respond("""{"error":"not-found"}""", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
                    req.url.encodedPath == "/tracks/88/lyrics" && req.url.parameters["format"] == "TEXT" -> {
                        requestedTextFormat = true
                        respond("""{"error":"should-not-request-text"}""", HttpStatusCode.BadRequest, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                    (req.url.host == "lrclib.net" && req.url.encodedPath == "/api/get") ||
                        (req.url.host == "censor.kajitsy.xyz" && req.url.encodedPath == "/lrclib/get") ->
                        respond(
                            """{"trackName":"Test","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":null,"plainLyrics":"Unsynced plain only"}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    (req.url.host == "lrclib.net" && req.url.encodedPath == "/api/search") ||
                        (req.url.host == "censor.kajitsy.xyz" && req.url.encodedPath == "/lrclib/search") ->
                        respond(
                            """[{"trackName":"Test","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":"[00:05.00] Synced from LRCLIB"}]""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            },
        )
        val api = YaMusicApi(client = client)
        val lyrics = api.lyricsFor(Track(id = "88", title = "Test", artists = "Artist", durationMs = 180_000L)).getOrThrow()
        assertFalse(requestedTextFormat, "CatalogApi.lyrics() must not fetch unsynced TEXT format")
        assertEquals("LRCLIB", lyrics.source)
        assertTrue(hasSyncedLyrics(lyrics))
        assertTrue(lyrics.text.isEmpty())
        assertEquals("Synced from LRCLIB", lyrics.synced.single().text)
    }

    @Test
    fun lyricsForKeepsLrclibPlainTextWhenNoSyncedLyricsAreAvailable() = runTest {
        val client = HttpClient(
            MockEngine { req ->
                when {
                    req.url.encodedPath == "/tracks/89/lyrics" ->
                        respond("""{"error":"not-found"}""", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
                    (req.url.host == "lrclib.net" && req.url.encodedPath == "/api/get") ||
                        (req.url.host == "censor.kajitsy.xyz" && req.url.encodedPath == "/lrclib/get") ->
                        respond(
                            """{"trackName":"Plain","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":null,"plainLyrics":"Plain verse only"}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    (req.url.host == "lrclib.net" && req.url.encodedPath == "/api/search") ||
                        (req.url.host == "censor.kajitsy.xyz" && req.url.encodedPath == "/lrclib/search") ->
                        respond(
                            """[{"trackName":"Plain","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":null,"plainLyrics":"Plain verse only"}]""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            },
        )
        val api = YaMusicApi(client = client)
        val lyrics = api.lyricsFor(Track(id = "89", title = "Plain", artists = "Artist", durationMs = 180_000L)).getOrThrow()
        assertFalse(hasSyncedLyrics(lyrics))
        assertTrue(lyrics.synced.isEmpty())
        assertEquals(listOf("Plain verse only"), lyrics.text)
    }

    @Test
    fun fullscreenAndTrackInfoPanelRenderWithPlainLyrics() {
        val sprite = loadRealSprite()
        val track = sampleTrack()
        val unsyncedOnly = Lyrics(text = listOf("Unsynced line A", "Unsynced line B"), synced = emptyList())
        val player = PlayerUiState(
            queue = listOf(track),
            index = 0,
            isPlaying = true,
            fullscreenOpen = true,
            sidePanel = PlayerSidePanel.Lyrics,
            lyrics = unsyncedOnly,
        )
        val scene = ImageComposeScene(width = 1100, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    FullscreenPlayer(
                        player = player,
                        narrow = false,
                        likedTrackIds = emptySet(),
                        onClose = {},
                        onTogglePlay = {},
                        onPrev = {},
                        onNext = {},
                        onSeek = {},
                        onToggleLike = {},
                        onToggleShuffle = {},
                        onCycleRepeat = {},
                        onSelectSidePanel = {},
                        onSelectQueueIndex = {},
                        onPlaySimilar = { _, _ -> },
                        onArtistClick = {},
                    )
                }
            }
        }
        try {
            val img = scene.render()
            assertEquals(1100, img.width)
        } finally {
            scene.close()
        }

        val panelScene = ImageComposeScene(width = 360, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    TrackInfoSidePanel(
                        panel = TrackInfoPanelUiState(track = track, lyrics = unsyncedOnly, loading = false),
                        likedTrackIds = emptySet(),
                        currentTrackId = track.id,
                        isPlaying = true,
                        onClose = {},
                        onPlayTrack = {},
                        onToggleLike = {},
                        onOpenAlbum = { _, _ -> },
                        onOpenArtist = {},
                        onOpenFullLyrics = {},
                        onPlaySimilar = { _, _ -> },
                    )
                }
            }
        }
        try {
            val img = panelScene.render()
            assertEquals(360, img.width)
        } finally {
            panelScene.close()
        }
    }

    @Test
    fun wheelScrollDurationAndShortestTargetHandleBoundariesAndWraparound() {
        // Inverse-delta bounds matching Chromium / yamusic-rs (6..12 frames at 60fps -> 100..200ms)
        assertEquals(200, wheelScrollDurationMs(0f, 100f))
        assertEquals(200, wheelScrollDurationMs(0.45f, 100f))
        assertEquals(100, wheelScrollDurationMs(20f, 100f))
        assertTrue(wheelScrollDurationMs(3f, 100f) in 100..200)

        // Wraparound shortest arc on infinite wheel
        assertEquals(-1f, shortestWheelTarget(0f, 9, 10), 0.001f)
        assertEquals(10f, shortestWheelTarget(9f, 0, 10), 0.001f)
        assertEquals(2f, shortestWheelTarget(0f, 2, 10), 0.001f)
        assertEquals(3.5f, shortestWheelTarget(3.5f, 0, 0), 0.001f)
        assertEquals(0f, shortestWheelTarget(-0.2f, 0, 5), 0.001f)

        // Velocity-preserving Chromium retargeting (UpdateTarget + EaseInOutWithInitialSlope)
        val idle = wheelRetargetSpec(remainingDeltaSlides = 0.45f, currentVelocitySlidesPerSec = 0f, slideHeightPx = 100f)
        assertEquals(0f, idle.initialSlope, 0.001f)
        assertEquals(200, idle.durationMs)

        val fast = wheelRetargetSpec(remainingDeltaSlides = 0.9f, currentVelocitySlidesPerSec = 12f, slideHeightPx = 100f)
        assertTrue(fast.initialSlope > 0f, "Expected positive initial slope when retargeting in same direction")
        assertTrue(fast.durationMs in 50..200)

        val reversed = wheelRetargetSpec(remainingDeltaSlides = -0.45f, currentVelocitySlidesPerSec = 6f, slideHeightPx = 100f)
        assertEquals(200, reversed.durationMs)
    }

    @Test
    fun waveCapsuleMarqueeSupportsDragToSeekAndClickWithoutInterference() {
        var seekTarget: Float? = null
        var clickCount = 0
        val scene = ImageComposeScene(width = 300, height = 100, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                Box(Modifier.width(240.dp)) {
                    WaveTrackTitlePill(
                        trackId = "t-drag",
                        title = "Очень длинное название трека которое прокручивается бегущей строкой на капсуле",
                        progress = 0.25f,
                        durationSec = 200f,
                        stageTight = false,
                        stageUltraTight = false,
                        onSeek = { seekTarget = it },
                        onClick = { clickCount++ },
                    )
                }
            }
        }
        try {
            scene.render(0L)
            // Drag across capsule to seek
            scene.sendPointerEvent(
                PointerEventType.Press,
                position = Offset(40f, 32f),
                timeMillis = 10L,
                buttons = PointerButtons(isPrimaryPressed = true),
                button = PointerButton.Primary,
            )
            scene.render(20_000_000L)
            scene.sendPointerEvent(
                PointerEventType.Move,
                position = Offset(140f, 32f),
                timeMillis = 30L,
                buttons = PointerButtons(isPrimaryPressed = true),
            )
            scene.render(40_000_000L)
            scene.sendPointerEvent(
                PointerEventType.Release,
                position = Offset(140f, 32f),
                timeMillis = 50L,
                button = PointerButton.Primary,
            )
            scene.render(60_000_000L)
            val committedSeek = assertNotNull(seekTarget, "Drag on overflowing marquee capsule must commit seek")
            assertTrue(committedSeek in 0.4f..0.8f, "Unexpected seek target: $committedSeek")
            assertEquals(0, clickCount, "Drag-to-seek must not also trigger click")

            // Simple click on capsule opens fullscreen
            seekTarget = null
            scene.sendPointerEvent(
                PointerEventType.Press,
                position = Offset(100f, 32f),
                timeMillis = 100L,
                buttons = PointerButtons(isPrimaryPressed = true),
                button = PointerButton.Primary,
            )
            scene.sendPointerEvent(
                PointerEventType.Release,
                position = Offset(100f, 32f),
                timeMillis = 120L,
                button = PointerButton.Primary,
            )
            scene.render(140_000_000L)
            assertEquals(1, clickCount, "Tap on overflowing marquee capsule must trigger click")
            assertEquals(null, seekTarget)
        } finally {
            scene.close()
        }
    }

    @Test
    fun appStoreTracksNavDirectionAndFullscreenSidePanelAndPillTabsAnimateCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        try {
            store.navigate(AppRoute.Collection)
            assertEquals(NavDirection.Tab, store.state.value.navDirection)

            store.navigate(AppRoute.Artist("artist-1"))
            assertEquals(NavDirection.Forward, store.state.value.navDirection)

            store.back()
            assertEquals(NavDirection.Back, store.state.value.navDirection)
            assertEquals(AppRoute.Collection, store.state.value.route)

            store.forward()
            assertEquals(NavDirection.Forward, store.state.value.navDirection)
            assertEquals(AppRoute.Artist("artist-1"), store.state.value.route)
        } finally {
            scope.cancel()
            api.close()
        }

        val sprite = loadRealSprite()
        val track = sampleTrack()
        var sidePanel by mutableStateOf(PlayerSidePanel.None)
        var selectedTab by mutableStateOf(0)
        val scene = ImageComposeScene(width = 1080, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Column {
                        PillTabs(
                            tabs = listOf("Треки", "Альбомы", "Плейлисты"),
                            selectedIndex = selectedTab,
                            onSelect = { selectedTab = it },
                        )
                        FullscreenPlayer(
                            player = PlayerUiState(
                                queue = listOf(track),
                                index = 0,
                                isPlaying = true,
                                fullscreenOpen = true,
                                sidePanel = sidePanel,
                                lyrics = Lyrics(synced = listOf(SyncLine(0f, 5f, "Synced line"))),
                            ),
                            narrow = false,
                            likedTrackIds = emptySet(),
                            onClose = {},
                            onTogglePlay = {},
                            onPrev = {},
                            onNext = {},
                            onSeek = {},
                            onToggleLike = {},
                            onToggleShuffle = {},
                            onCycleRepeat = {},
                            onSelectSidePanel = {},
                            onSelectQueueIndex = {},
                            onPlaySimilar = { _, _ -> },
                            onArtistClick = {},
                        )
                    }
                }
            }
        }
        try {
            scene.render(0L)
            selectedTab = 1
            sidePanel = PlayerSidePanel.Queue
            scene.render(100_000_000L)
            selectedTab = 2
            sidePanel = PlayerSidePanel.Lyrics
            scene.render(250_000_000L)
            sidePanel = PlayerSidePanel.None
            scene.render(400_000_000L)
        } finally {
            scene.close()
        }
    }

    @Test
    fun waveCapsuleOverflowDetectionAndMarqueeRenderingWorkForShortAndLongTitles() {
        var shortOverflows = true
        var longOverflows = false
        var emptyOverflows = true
        val scene = ImageComposeScene(width = 400, height = 200, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                val typo = YaWaveTheme.typography
                val measurer = rememberTextMeasurer()
                val style = TextStyle(
                    fontFamily = typo.headlineFontFamily,
                    fontSize = typo.fontSizeHeadlineXs,
                    fontWeight = FontWeight.Bold,
                )
                emptyOverflows = doesWaveCapsuleTitleOverflow("", 180, style, measurer)
                shortOverflows = doesWaveCapsuleTitleOverflow("Hi", 260, style, measurer)
                longOverflows = doesWaveCapsuleTitleOverflow(
                    "Очень длинное название песни которое точно не помещается в капсулу волны",
                    160,
                    style,
                    measurer,
                )
                Column {
                    Box(Modifier.width(220.dp)) {
                        WaveTrackTitlePill(
                            trackId = "t-short",
                            title = "Short",
                            progress = 0.4f,
                            durationSec = 180f,
                            stageTight = false,
                            stageUltraTight = false,
                            onSeek = {},
                            onClick = {},
                        )
                    }
                    Box(Modifier.width(220.dp)) {
                        WaveTrackTitlePill(
                            trackId = "t-long",
                            title = "Очень длинное название песни которое точно не помещается в капсулу волны",
                            progress = 0.6f,
                            durationSec = 240f,
                            stageTight = false,
                            stageUltraTight = false,
                            onSeek = {},
                            onClick = {},
                        )
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(1_500_000_000L)
            scene.render(2_500_000_000L)
            assertFalse(emptyOverflows)
            assertFalse(shortOverflows)
            assertTrue(longOverflows)
        } finally {
            scene.close()
        }
    }

    @Test
    fun playPauseAndWheelScrollAnimationsRenderAcrossFramesWithoutError() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val track = sampleTrack(title = "Очень длинное название трека для проверки бегущей строки на капсуле")
        val wheel = listOf(
            WheelItem(name = "Любимое", seeds = listOf("user:onyourwave"), color = RgbColor(255, 80, 120)),
            WheelItem(name = "Бодрое", description = "Настроение", seeds = listOf("mood:energetic")),
            WheelItem(name = "Спокойное", description = "Настроение", seeds = listOf("mood:calm")),
            WheelItem(name = "Вечернее", seeds = listOf("mood:evening")),
            WheelItem(name = "Ночное", seeds = listOf("mood:night")),
        )
        var playing by mutableStateOf(false)
        val scene = ImageComposeScene(width = 1024, height = 760, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    val uiState = AppUiState(
                        wave = WaveUiState(wheel = wheel, selectedWheelIndex = 0),
                        player = PlayerUiState(
                            queue = listOf(track),
                            index = 0,
                            isPlaying = playing,
                            positionSec = 42f,
                        ),
                    )
                    WavePage(state = uiState, store = store, narrow = false)
                }
            }
        }
        try {
            scene.render(0L)
            // Send mouse wheel scroll over left wheel area
            scene.sendPointerEvent(
                eventType = PointerEventType.Scroll,
                position = Offset(140f, 360f),
                scrollDelta = Offset(0f, 2f),
            )
            scene.render(50_000_000L)
            playing = true
            scene.render(150_000_000L)
            scene.render(350_000_000L)
            playing = false
            scene.render(500_000_000L)
        } finally {
            scene.close()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun sidebarTabSwitchBackArrowAndPlayerBarPlayPauseAnimateCleanly() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val track = sampleTrack()
        var currentRoute by mutableStateOf<AppRoute>(AppRoute.Collection)
        var collapsed by mutableStateOf(false)
        var showBack by mutableStateOf(true)
        var canBack by mutableStateOf(true)
        var isPlaying by mutableStateOf(false)
        var showPanel by mutableStateOf(false)

        val scene = ImageComposeScene(width = 1080, height = 760, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    val uiState = AppUiState(
                        route = currentRoute,
                        sidebarCollapsed = collapsed,
                        canBack = canBack,
                        trackInfoPanel = if (showPanel) TrackInfoPanelUiState(track = track, loading = false) else null,
                        player = PlayerUiState(queue = listOf(track), index = 0, isPlaying = isPlaying, positionSec = 30f),
                    )
                    AppShell(
                        state = uiState,
                        store = store,
                        onLogout = {},
                        pageContent = {
                            Column {
                                NavArrows(
                                    canBack = canBack,
                                    canForward = false,
                                    onBack = {},
                                    onForward = {},
                                    title = "Раздел",
                                    showBack = showBack,
                                )
                                TrackRow(
                                    track = track,
                                    onPlay = {},
                                    isCurrent = true,
                                    isPlaying = isPlaying,
                                )
                                MiniPlayer(
                                    player = uiState.player,
                                    isLiked = false,
                                    onTogglePlay = {},
                                    onToggleLike = {},
                                    onOpenFullscreen = {},
                                )
                                MobileNavbar(
                                    currentRoute = currentRoute,
                                    accountName = "User",
                                    accountLogin = "user",
                                    avatarUrl = null,
                                    darkTheme = true,
                                    onSelectRoute = {},
                                    onOpenHistory = {},
                                    onToggleTheme = {},
                                    onOpenSettings = {},
                                    onOpenShortcuts = {},
                                    onLogout = {},
                                )
                            }
                        },
                    )
                }
            }
        }
        try {
            scene.render(0L)
            currentRoute = AppRoute.Trends
            isPlaying = true
            showPanel = true
            scene.render(100_000_000L)
            collapsed = true
            canBack = false
            scene.render(250_000_000L)
            showBack = false
            showPanel = false
            isPlaying = false
            currentRoute = AppRoute.Search
            scene.render(450_000_000L)
        } finally {
            scene.close()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun fullscreenQueuePanelRendersWithPureWhitePlayPauseGlyphs() {
        val sprite = loadRealSprite()
        val playSmallSvg = sprite?.svgBytes(YaIconId.PlaySmall.symbolId)?.decodeToString()
        val pauseSmallSvg = sprite?.svgBytes(YaIconId.PauseSmall.symbolId)?.decodeToString()
        if (sprite != null) {
            assertTrue(playSmallSvg != null && playSmallSvg.contains("<path"), "Expected PlaySmall SVG in sprite sheet")
            assertTrue(pauseSmallSvg != null && pauseSmallSvg.contains("<path"), "Expected PauseSmall SVG in sprite sheet")
            // Unlike play_filled_xs/pause_filled_xs (24x24 circle with cutout), PlaySmall/PauseSmall have no enclosing circle
            assertFalse(playSmallSvg.contains("M24 12C24 18.6274"), "PlaySmall must not contain filled-circle outline")
            assertFalse(pauseSmallSvg.contains("M24 12C24 18.6274"), "PauseSmall must not contain filled-circle outline")
        }

        val current = sampleTrack()
        val upcoming = Track(id = "43", title = "Следующий трек", artists = "Artist", durationMs = 200_000L)
        var playing by mutableStateOf(true)
        var toggleCalls = 0
        val scene = ImageComposeScene(width = 1100, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    FullscreenPlayer(
                        player = PlayerUiState(
                            queue = listOf(current, upcoming),
                            index = 0,
                            isPlaying = playing,
                            fullscreenOpen = true,
                            sidePanel = PlayerSidePanel.Queue,
                            sourceTitle = "Grad!ent",
                        ),
                        narrow = false,
                        likedTrackIds = setOf(current.id),
                        onClose = {},
                        onTogglePlay = { toggleCalls++ },
                        onPrev = {},
                        onNext = {},
                        onSeek = {},
                        onToggleLike = {},
                        onToggleShuffle = {},
                        onCycleRepeat = {},
                        onSelectSidePanel = {},
                        onSelectQueueIndex = {},
                        onPlaySimilar = { _, _ -> },
                        onArtistClick = {},
                    )
                }
            }
        }
        try {
            val playingImg = scene.render(0L)
            assertEquals(1100, playingImg.width)
            playing = false
            val pausedImg = scene.render(100_000_000L)
            assertEquals(1100, pausedImg.width)
            assertEquals(0, toggleCalls)
        } finally {
            scene.close()
        }
    }
}
