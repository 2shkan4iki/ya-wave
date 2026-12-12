package com.yawave.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.components.AccountDropdownMenu
import com.yawave.app.ui.components.ListEntityDropdownMenu
import com.yawave.app.ui.components.ListEntityKind
import com.yawave.app.ui.shell.DesktopNavbar
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.ListPageUiState
import com.yawave.app.ui.state.WaveAnimationStyle
import com.yawave.app.ui.state.WaveUiState
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.OriginalVibeRenderer
import com.yawave.app.ui.wave.VibePalette
import com.yawave.app.ui.wave.VibeUniforms
import com.yawave.app.ui.wave.VibeWorkerState
import com.yawave.app.ui.wave.createPremulRgbaBitmap
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalComposeUiApi::class)
class WaveAndUiParityTest {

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

    @Test
    fun createPremulRgbaBitmapCreatesExactDimensionsOnJvm() {
        val renderer = OriginalVibeRenderer(res = 64, grid = 4)
        val state = VibeWorkerState(initialTime = 5.0)
        val uniforms = VibeUniforms()
        state.setPalette(VibePalette.DEFAULT)
        state.step(40.0, uniforms)
        assertTrue(renderer.renderFrame(uniforms) > 0)

        val bmp = createPremulRgbaBitmap(renderer.res, renderer.res, renderer.rgbaBuffer)
        assertEquals(64, bmp.width)
        assertEquals(64, bmp.height)
    }

    @Test
    fun wavePageRendersBothOriginalAndAuraStylesWithWheelAndFitTitle() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val wheel = listOf(
            WheelItem(name = "Любимое", seeds = listOf("user:onyourwave"), color = RgbColor(255, 80, 120)),
            WheelItem(name = "Прожить эту грусть", description = "Настроение", seeds = listOf("mood:sad")),
            WheelItem(name = "Тренируюсь под гиперпоп", seeds = listOf("genre:hyperpop")),
        )

        for (style in listOf(WaveAnimationStyle.Original, WaveAnimationStyle.Aura)) {
            val uiState = AppUiState(
                waveAnimationStyle = style,
                wave = WaveUiState(wheel = wheel, selectedWheelIndex = 0),
            )
            val scene = ImageComposeScene(width = 960, height = 720, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        WavePage(state = uiState, store = store, narrow = false)
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(960, img.width)
                assertEquals(720, img.height)
            } finally {
                scene.close()
            }
        }
        scope.cancel()
        api.close()
    }

    @Test
    fun fitWaveTitleRendersLongSingleWordWithoutMidWordOverflowInNarrowStage() {
        var measuredSize = -1
        var lineCountAtMeasuredSize = -1
        val scene = ImageComposeScene(width = 320, height = 200, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                val typo = YaWaveTheme.typography
                val measurer = rememberTextMeasurer()
                measuredSize = measureFitWaveFontSize(
                    text = "Любимое",
                    maxLines = 2,
                    compact = false,
                    availWidthPx = 260,
                    fontFamily = typo.headlineFontFamily,
                    textMeasurer = measurer,
                )
                lineCountAtMeasuredSize = measurer.measure(
                    text = "Любимое",
                    style = TextStyle(
                        fontFamily = typo.headlineFontFamily,
                        fontSize = measuredSize.sp,
                        lineHeight = (measuredSize * 1.06f).sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    constraints = Constraints(maxWidth = 260),
                ).lineCount
                Box(Modifier.width(260.dp)) {
                    FitWaveTitle(text = "Любимое", maxLines = 2, compact = false)
                }
            }
        }
        try {
            val img = scene.render()
            assertEquals(320, img.width)
            assertEquals(200, img.height)
            assertTrue(measuredSize in 28..96, "Expected valid scaled font size, got $measuredSize")
            assertEquals(1, lineCountAtMeasuredSize, "Single word 'Любимое' must not split mid-word across lines")
        } finally {
            scene.close()
        }
    }

    @Test
    fun waveWheelShowsWhitePlayOverlayOnHoverAndHidesOnExit() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val wheel = listOf(
            WheelItem(name = "Любимое", seeds = listOf("user:onyourwave")),
            WheelItem(name = "Бодрое", seeds = listOf("mood:energetic")),
            WheelItem(name = "Спокойное", seeds = listOf("mood:calm")),
        )
        val uiState = AppUiState(
            waveAnimationStyle = WaveAnimationStyle.Aura,
            wave = WaveUiState(wheel = wheel, selectedWheelIndex = 0),
        )
        val scene = ImageComposeScene(width = 1000, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    WavePage(state = uiState, store = store, narrow = false)
                }
            }
        }
        try {
            // Center wheel slot (p = 0) in 40% left column (areaW = 400):
            // wrapX = 400 - 320 = 80, arcX = 80, icon center = (80 + 40, 360) = (120, 360)
            fun iconRegionHash(img: org.jetbrains.skia.Image): Int {
                val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
                var hash = 1
                for (y in 340..380 step 4) {
                    for (x in 100..140 step 4) {
                        hash = 31 * hash + bmp.getColor(x, y)
                    }
                }
                return hash
            }

            val idleImg = scene.render(nanoTime = 0L)
            val idleHash = iconRegionHash(idleImg)

            // Hover over center wheel row label (x=210, y=360) -> PlayFilled white icon must appear over icon box
            scene.sendPointerEvent(PointerEventType.Move, Offset(210f, 360f))
            scene.render(nanoTime = 16_000_000L)
            scene.render(nanoTime = 32_000_000L)
            val hoveredImg = scene.render(nanoTime = 300_000_000L)
            val hoveredHash = iconRegionHash(hoveredImg)

            assertNotEquals(
                idleHash,
                hoveredHash,
                "Hovering a wave wheel item must visually reveal the white Play overlay on its icon",
            )

            // Move pointer away to right stage -> Play overlay fades back out
            scene.sendPointerEvent(PointerEventType.Move, Offset(700f, 360f))
            scene.render(nanoTime = 316_000_000L)
            scene.render(nanoTime = 332_000_000L)
            val exitedImg = scene.render(nanoTime = 600_000_000L)
            val exitedHash = iconRegionHash(exitedImg)

            assertEquals(
                idleHash,
                exitedHash,
                "Moving pointer off wave wheel item must hide the Play overlay",
            )
        } finally {
            scene.close()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun sidebarCollapseButtonAppearsOnlyWhenSidebarIsHovered() {
        val sprite = loadRealSprite()
        val scene = ImageComposeScene(width = 400, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    DesktopNavbar(
                        currentRoute = AppRoute.Wave,
                        collapsed = false,
                        pins = emptyList(),
                        accountName = "Дмитрий Тарханов",
                        accountLogin = "dmitry",
                        avatarUrl = null,
                        hasPlus = true,
                        darkTheme = true,
                        onSelectRoute = {},
                        onToggleCollapse = {},
                        onOpenPin = {},
                        onOpenHistory = {},
                        onToggleTheme = {},
                        onOpenSettings = {},
                        onOpenShortcuts = {},
                        onLogout = {},
                    )
                }
            }
        }
        try {
            // 1. Initial render without hover: region around collapse button (x=184..200, y=18..46)
            val idleImg = scene.render(nanoTime = 0L)
            val idlePixel = org.jetbrains.skia.Bitmap.makeFromImage(idleImg).getColor(192, 32)

            // 2. Pointer moves into sidebar -> recompose, start animation, advance past 150ms -> collapse button appears
            scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 100f))
            scene.render(nanoTime = 16_000_000L)
            scene.render(nanoTime = 32_000_000L)
            val hoveredImg = scene.render(nanoTime = 300_000_000L)
            val hoveredPixel = org.jetbrains.skia.Bitmap.makeFromImage(hoveredImg).getColor(192, 32)

            assertNotEquals(
                idlePixel,
                hoveredPixel,
                "Collapse button area should change visually when sidebar is hovered",
            )

            // 3. Pointer moves outside sidebar -> recompose, start fade-out, advance past 150ms -> returns to idle (hidden)
            scene.sendPointerEvent(PointerEventType.Move, Offset(350f, 100f))
            scene.render(nanoTime = 316_000_000L)
            scene.render(nanoTime = 332_000_000L)
            val exitedImg = scene.render(nanoTime = 600_000_000L)
            val exitedPixel = org.jetbrains.skia.Bitmap.makeFromImage(exitedImg).getColor(192, 32)

            assertEquals(
                idlePixel,
                exitedPixel,
                "Collapse button area should return to hidden after pointer exits sidebar",
            )
        } finally {
            scene.close()
        }
    }

    @Test
    fun accountDropdownMenuRendersInDarkAndLightTheme() {
        val sprite = loadRealSprite()
        for (dark in listOf(true, false)) {
            val scene = ImageComposeScene(width = 500, height = 700, density = Density(1f)) {
                YaWaveTheme(dark = dark) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        AccountDropdownMenu(
                            expanded = true,
                            onDismiss = {},
                            accountName = "Дмитрий Тарханов",
                            accountLogin = "dmitry",
                            avatarUrl = null,
                            darkTheme = dark,
                            hasPlus = true,
                            lang = "ru",
                            onOpenHistory = {},
                            onToggleTheme = {},
                            onSetDarkTheme = {},
                            onSelectLang = {},
                            onOpenSettings = {},
                            onOpenShortcuts = {},
                            onLogout = {},
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(500, img.width)
                assertEquals(700, img.height)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun listPageAndEntityMenusRenderForLikesPlaylistAndAlbum() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val sampleTrack = Track(id = "1", title = "Imbalance", artists = "5opka, MellSher", durationMs = 180_000L)
        val ownPlaylist = Playlist(uid = "42", kind = "1001", title = "Просто кайф", owner = "Дмитрий")
        val album = Album(id = "99", title = "HYPERPOP ATTACK", artists = "Midix", year = 2021, likes = 4409L)

        val pages = listOf(
            ListPageUiState(target = "likes", title = "Мне нравится", tracks = listOf(sampleTrack)),
            ListPageUiState(target = "playlist:42:1001", title = "Просто кайф", playlist = ownPlaylist, isOwnPlaylist = true, tracks = listOf(sampleTrack)),
            ListPageUiState(target = "album:99", title = "HYPERPOP ATTACK", album = album, tracks = listOf(sampleTrack)),
        )
        for (page in pages) {
            val uiState = AppUiState(uid = "42", accountName = "Дмитрий", listPage = page, likedAlbumIds = setOf("99"))
            val scene = ImageComposeScene(width = 960, height = 640, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        ListPage(state = uiState, store = store, narrow = false)
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(960, img.width)
                assertEquals(640, img.height)
            } finally {
                scene.close()
            }
        }

        for (kind in ListEntityKind.entries) {
            val scene = ImageComposeScene(width = 400, height = 560, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        ListEntityDropdownMenu(
                            kind = kind,
                            expanded = true,
                            onDismiss = {},
                            isPinned = kind == ListEntityKind.Likes,
                            isLiked = kind == ListEntityKind.Album,
                            isOwnPlaylist = kind == ListEntityKind.Playlist,
                            hasDescription = false,
                            ownPlaylists = listOf(ownPlaylist),
                            shareLink = "https://music.yandex.ru/album/99",
                            onTogglePin = {},
                            onToggleLike = {},
                            onPlayTrailer = {},
                            onStartWave = {},
                            onAddToPlaylist = {},
                            onCreatePlaylist = {},
                            onDownload = {},
                            onCopyLink = {},
                            onEditTitle = {},
                            onEditDescription = {},
                            onEditCover = {},
                            onDeletePlaylist = {},
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(400, img.width)
                assertEquals(560, img.height)
            } finally {
                scene.close()
            }
        }
        scope.cancel()
        api.close()
    }

    @Test
    fun waveSurfacePaletteAdaptsForLightThemeAndMediaBackdrop() {
        val darkClean = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false)
        assertEquals(androidx.compose.ui.graphics.Color.Black, darkClean.baseBg)
        assertEquals(false, darkClean.useDarkContent)
        assertEquals(androidx.compose.ui.graphics.Color.White, darkClean.titleColor)
        assertEquals(1f, darkClean.auraAlpha)

        val lightClean = resolveWaveSurfacePalette(isDark = false, hasMediaBackdrop = false)
        assertTrue(lightClean.baseBg.red > 0.9f && lightClean.baseBg.green > 0.9f && lightClean.baseBg.blue > 0.9f)
        assertEquals(true, lightClean.useDarkContent)
        assertTrue(lightClean.titleColor.red < 0.2f && lightClean.titleColor.green < 0.2f && lightClean.titleColor.blue < 0.2f)
        assertTrue(lightClean.auraAlpha < 0.8f)

        val lightMedia = resolveWaveSurfacePalette(isDark = false, hasMediaBackdrop = true)
        assertTrue(lightMedia.baseBg.red > 0.9f)
        assertEquals(false, lightMedia.useDarkContent)
        assertEquals(androidx.compose.ui.graphics.Color.White, lightMedia.titleColor)
    }

    @Test
    fun wavePageRendersLightThemeOnDesktopAndMobile() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val wheel = listOf(
            WheelItem(name = "Любимое", seeds = listOf("user:onyourwave"), color = RgbColor(255, 80, 120)),
            WheelItem(name = "Бодрое", description = "Настроение", seeds = listOf("mood:energetic")),
        )
        val uiState = AppUiState(
            waveAnimationStyle = WaveAnimationStyle.Aura,
            wave = WaveUiState(wheel = wheel, selectedWheelIndex = 0),
        )
        for (narrow in listOf(false, true)) {
            val w = if (narrow) 390 else 960
            val h = if (narrow) 844 else 720
            val scene = ImageComposeScene(width = w, height = h, density = Density(1f)) {
                YaWaveTheme(dark = false) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        WavePage(state = uiState, store = store, narrow = narrow)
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
        scope.cancel()
        api.close()
    }

    @Test
    fun waveDisplayTitlesUseMyWaveWhenNoCustomStationIsActive() {
        val defaultSource = resolveWaveSourceLabel(
            canPinWave = false,
            sourceTitle = "",
            selectedName = "Назад к привычному",
            myWaveLabel = "Моя волна",
            langCode = "ru",
        )
        val defaultTop = resolveWaveTopHeaderLabel(
            canPinWave = false,
            sourceTitle = "",
            sourceLabel = defaultSource,
            myWaveLabel = "Моя волна",
            langCode = "ru",
        )
        val defaultStagePaused = resolveWaveStageTitle(
            isPlayingWave = false,
            currentTrackArtists = "UEKI, TOLCHONOV, glichery",
            topHeaderLabel = defaultTop,
        )
        assertEquals("Моя волна", defaultSource)
        assertEquals("Моя волна", defaultTop)
        assertEquals("Моя волна", defaultStagePaused)

        val defaultStagePlaying = resolveWaveStageTitle(
            isPlayingWave = true,
            currentTrackArtists = "UEKI, TOLCHONOV, glichery",
            topHeaderLabel = defaultTop,
        )
        assertEquals("UEKI, TOLCHONOV, glichery", defaultStagePlaying)

        val customSource = resolveWaveSourceLabel(
            canPinWave = true,
            sourceTitle = "Моя волна по «Linkin Park»",
            selectedName = "Назад к привычному",
            myWaveLabel = "Моя волна",
            langCode = "ru",
        )
        val customTop = resolveWaveTopHeaderLabel(
            canPinWave = true,
            sourceTitle = "Моя волна по «Linkin Park»",
            sourceLabel = customSource,
            myWaveLabel = "Моя волна",
            langCode = "ru",
        )
        val customStagePaused = resolveWaveStageTitle(
            isPlayingWave = false,
            currentTrackArtists = "Linkin Park",
            topHeaderLabel = customTop,
        )
        assertEquals("Linkin Park", customTop)
        assertEquals("Linkin Park", customStagePaused)
    }

    @Test
    fun backToFamiliarWheelItemResetsWaveSettings() {
        val defaultItem = WheelItem(
            name = "Назад к привычному",
            seeds = listOf(com.yawave.app.network.model.WAVE),
        )
        val customItem = WheelItem(
            name = "Рок",
            seeds = listOf("genre:rock"),
        )
        assertTrue(defaultItem.isDefaultWave())
        assertFalse(customItem.isDefaultWave())

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi()
        val store = AppStore(api = api, scope = scope)
        store.toggleWaveSetting("settingMoodEnergy:active")
        store.toggleWaveSetting("settingDiversity:discover")
        assertEquals(
            setOf("settingMoodEnergy:active", "settingDiversity:discover"),
            store.state.value.wave.selectedSettings,
        )

        store.playWave(
            seedOverride = defaultItem.seeds,
            titleOverride = defaultItem.name,
            resetSettings = defaultItem.isDefaultWave(),
        )
        assertTrue(
            store.state.value.wave.selectedSettings.isEmpty(),
            "Selecting 'Назад к привычному' must reset wave settings",
        )
        assertEquals(com.yawave.app.network.model.WAVE, store.state.value.wave.activeStation)
        scope.cancel()
        api.close()
    }

    @Test
    fun lazyScrollbarMetricsReflectShortAndLongPlaylists() {
        val shortList = com.yawave.app.ui.components.computeLazyScrollbarMetrics(
            totalItems = 5,
            visibleItemsCount = 5,
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 0,
            firstVisibleItemSize = 64,
            canScrollBackward = false,
            canScrollForward = false,
        )
        assertFalse(shortList.visible)

        val longTop = com.yawave.app.ui.components.computeLazyScrollbarMetrics(
            totalItems = 100,
            visibleItemsCount = 10,
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 0,
            firstVisibleItemSize = 64,
            canScrollBackward = false,
            canScrollForward = true,
        )
        assertTrue(longTop.visible)
        assertEquals(0f, longTop.scrollFraction)
        assertEquals(0.10f, longTop.thumbFraction, 0.001f)

        val longMid = com.yawave.app.ui.components.computeLazyScrollbarMetrics(
            totalItems = 100,
            visibleItemsCount = 10,
            firstVisibleItemIndex = 45,
            firstVisibleItemScrollOffset = 0,
            firstVisibleItemSize = 64,
            canScrollBackward = true,
            canScrollForward = true,
        )
        assertTrue(longMid.visible)
        assertEquals(0.5f, longMid.scrollFraction, 0.001f)

        val longBottom = com.yawave.app.ui.components.computeLazyScrollbarMetrics(
            totalItems = 100,
            visibleItemsCount = 10,
            firstVisibleItemIndex = 90,
            firstVisibleItemScrollOffset = 0,
            firstVisibleItemSize = 64,
            canScrollBackward = true,
            canScrollForward = false,
        )
        assertTrue(longBottom.visible)
        assertEquals(1f, longBottom.scrollFraction)

        // Scrollbar starts below the search bar while visible, and docks at minTopPadding once scrolled away
        assertEquals(
            320f,
            com.yawave.app.ui.components.computeScrollbarTopPaddingPx(minTopPaddingPx = 8f, anchorBottomPx = 320f),
        )
        assertEquals(
            8f,
            com.yawave.app.ui.components.computeScrollbarTopPaddingPx(minTopPaddingPx = 8f, anchorBottomPx = 2f),
        )
        assertEquals(
            8f,
            com.yawave.app.ui.components.computeScrollbarTopPaddingPx(minTopPaddingPx = 8f, anchorBottomPx = null),
        )
    }

    @Test
    fun playlistCardSubtitleIncludesAuthorAndTrackCountIncludingLikes() {
        val likesAuthor = com.yawave.app.ui.components.resolvePlaylistAuthor(
            owner = "",
            target = "playlist:42:3",
            currentUid = "42",
            accountName = "Kirill",
        )
        assertEquals("Kirill", likesAuthor)
        assertEquals(
            "Kirill\u00A0· 1\u202F556\u00A0треков",
            com.yawave.app.ui.components.formatPlaylistSubtitle(likesAuthor, "1\u2008556 треков"),
        )

        val foreignAuthor = com.yawave.app.ui.components.resolvePlaylistAuthor(
            owner = "Дмитрий Тархановский",
            target = "playlist:999:1001",
            currentUid = "42",
            accountName = "Kirill",
        )
        assertEquals("Дмитрий Тархановский", foreignAuthor)
        assertEquals(
            "Дмитрий Тархановский\u00A0· 1\u202F556\u00A0треков",
            com.yawave.app.ui.components.formatPlaylistSubtitle(foreignAuthor, "1\u2008556 треков"),
        )

        val foreignLikesNoOwner = com.yawave.app.ui.components.resolvePlaylistAuthor(
            owner = "",
            target = "playlist:999:3",
            currentUid = "42",
            accountName = "Kirill",
            playlistKind = "3",
        )
        assertEquals("", foreignLikesNoOwner, "Another user's 'Мне нравится' must never fall back to current user's name")
        assertEquals(
            "1\u202F556\u00A0треков",
            com.yawave.app.ui.components.formatPlaylistSubtitle(foreignLikesNoOwner, "1\u2008556 треков"),
        )
    }
}
