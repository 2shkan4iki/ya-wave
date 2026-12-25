package com.yawave.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.screens.ArtistPage
import com.yawave.app.ui.screens.ListPage
import com.yawave.app.ui.screens.WavePage
import com.yawave.app.ui.shell.AppShell
import com.yawave.app.ui.shell.DesktopNavbar
import com.yawave.app.ui.shell.FullscreenPlayer
import com.yawave.app.ui.shell.MouseNavDebounce
import com.yawave.app.ui.shell.MouseNavDirection
import com.yawave.app.ui.shell.classifyAwtMouseNavButton
import com.yawave.app.ui.shell.dispatchAwtMouseNavEvent
import java.awt.Panel
import java.awt.event.MouseEvent
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.ArtistPageUiState
import com.yawave.app.ui.state.ListPageUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.TrackInfoPanelUiState
import com.yawave.app.ui.state.WaveUiState
import com.yawave.app.ui.theme.YaWaveTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@OptIn(ExperimentalComposeUiApi::class)
class TwelveFixesVerificationTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun mockApi(
        onRequest: (HttpRequestData) -> Pair<HttpStatusCode, String>,
    ): YaMusicApi {
        val engine = MockEngine { req ->
            val (status, body) = onRequest(req)
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        return YaMusicApi(client = HttpClient(engine))
    }

    @Test
    fun awtMouseButtonClassificationHandlesWindowsWaylandAndX11() {
        // Non-X11 toolkits (Windows WToolkit, macOS LWCToolkit, native Wayland WLToolkit)
        assertEquals(MouseNavDirection.Back, classifyAwtMouseNavButton(4, isX11Toolkit = false))
        assertEquals(MouseNavDirection.Forward, classifyAwtMouseNavButton(5, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(1, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(2, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(3, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(6, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(7, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(8, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(9, isX11Toolkit = false))
        assertNull(classifyAwtMouseNavButton(0, isX11Toolkit = false))

        // OpenJDK XToolkit (X11 / XWayland): X11 8/9 -> AWT 6/7, while AWT 4/5 is horizontal scroll
        assertEquals(MouseNavDirection.Back, classifyAwtMouseNavButton(6, isX11Toolkit = true))
        assertEquals(MouseNavDirection.Forward, classifyAwtMouseNavButton(7, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(4, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(5, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(1, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(2, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(3, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(8, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(9, isX11Toolkit = true))
        assertNull(classifyAwtMouseNavButton(0, isX11Toolkit = true))
    }

    @Test
    fun awtMouseNavDispatcherFiresOnPressAndConsumesPressReleaseClick() {
        val source = Panel()
        fun makeEvent(id: Int, button: Int) = MouseEvent(source, id, 0L, 0, 0, 0, 1, false, button)

        var backs = 0
        var forwards = 0

        val pressBack = makeEvent(MouseEvent.MOUSE_PRESSED, 6)
        assertTrue(dispatchAwtMouseNavEvent(pressBack, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertTrue(pressBack.isConsumed)
        assertEquals(1, backs)
        assertEquals(0, forwards)

        val releaseBack = makeEvent(MouseEvent.MOUSE_RELEASED, 6)
        assertTrue(dispatchAwtMouseNavEvent(releaseBack, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertTrue(releaseBack.isConsumed)
        assertEquals(1, backs)

        val clickForward = makeEvent(MouseEvent.MOUSE_CLICKED, 7)
        assertTrue(dispatchAwtMouseNavEvent(clickForward, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertTrue(clickForward.isConsumed)
        assertEquals(0, forwards)

        val pressForward = makeEvent(MouseEvent.MOUSE_PRESSED, 7)
        assertTrue(dispatchAwtMouseNavEvent(pressForward, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertTrue(pressForward.isConsumed)
        assertEquals(1, forwards)

        // Already-consumed event is ignored
        assertFalse(dispatchAwtMouseNavEvent(pressBack, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertEquals(1, backs)

        // Horizontal scroll (AWT 4/5) on XToolkit is untouched
        val hScroll = makeEvent(MouseEvent.MOUSE_PRESSED, 4)
        assertFalse(dispatchAwtMouseNavEvent(hScroll, { backs++ }, { forwards++ }, isX11Toolkit = true))
        assertFalse(hScroll.isConsumed)
        assertEquals(1, backs)
    }

    @Test
    fun mouseNavDebouncePreventsDoubleFireFromAwtAndPointerInput() {
        val debounce = MouseNavDebounce(minIntervalMs = 100L)
        assertTrue(debounce.tryAcquire(), "First navigation event should be accepted")
        assertFalse(debounce.tryAcquire(), "Immediate duplicate from second input source must be suppressed")
    }

    @Test
    fun releaseCardParsesDateAndTypeFromReleaseOrAlbumFallback() {
        val withReleaseDate = Json.parseToJsonElement(
            """
            {
              "release": {
                "releaseDate": "2026-03-14T00:00:00+03:00",
                "album": {
                  "id": 99,
                  "title": "New Single",
                  "type": "single",
                  "artists": [{"id": 1, "name": "17 SEVENTEEN"}]
                }
              }
            }
            """.trimIndent(),
        )
        val card1 = JsonParsers.releaseCard(withReleaseDate)
        assertNotNull(card1)
        assertEquals("New Single", card1.title)
        assertEquals("17 SEVENTEEN", card1.subtitle)
        assertTrue(card1.year.contains("14 марта 2026"), "Expected date in year: ${card1.year}")
        assertTrue(card1.year.contains("Сингл"), "Expected type in year: ${card1.year}")

        val withAlbumFallback = Json.parseToJsonElement(
            """
            {
              "release": {
                "album": {
                  "id": 100,
                  "title": "LP Album",
                  "type": "album",
                  "year": 2025,
                  "artists": [{"id": 2, "name": "Artist B"}]
                }
              }
            }
            """.trimIndent(),
        )
        val card2 = JsonParsers.releaseCard(withAlbumFallback)
        assertNotNull(card2)
        assertEquals("2025 · Альбом", card2.year)
    }

    @Test
    fun artistLikeAndDislikeToggleMutuallyExcludeAndCallApi() = runTest {
        val calledPaths = mutableListOf<String>()
        val api = mockApi { req ->
            calledPaths += req.url.encodedPath
            HttpStatusCode.OK to """{"result":"ok"}"""
        }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = 777L, login = "u")),
        )

        store.toggleLikeArtist("42", "17 SEVENTEEN")
        assertTrue("42" in store.state.value.likedArtistIds)
        assertFalse("42" in store.state.value.dislikedArtistIds)

        store.toggleDislikeArtist("42", "17 SEVENTEEN")
        assertFalse("42" in store.state.value.likedArtistIds)
        assertTrue("42" in store.state.value.dislikedArtistIds)

        store.toggleLikeArtist("42", "17 SEVENTEEN")
        assertTrue("42" in store.state.value.likedArtistIds)
        assertFalse("42" in store.state.value.dislikedArtistIds)

        assertEquals("https://music.yandex.ru/artist/42", ApiLinks.artistLink("42"))
        api.close()
    }

    @Test
    fun artistTracksListLoadsArtistCoverAndRussianPluralCount() = runTest {
        val api = mockApi { req ->
            when {
                req.url.encodedPath.endsWith("/artists/55/brief-info") -> HttpStatusCode.OK to """
                    {"artist":{"id":55,"name":"5opka","cover":{"uri":"avatars.yandex.net/artist55/%%"}}}
                """.trimIndent()
                req.url.encodedPath.endsWith("/artists/55/tracks") -> HttpStatusCode.OK to """
                    {"result":{"tracks":[
                      {"id":"1","title":"XXL","durationMs":153000,"artists":[{"id":55,"name":"5opka"}]},
                      {"id":"2","title":"42","durationMs":102000,"artists":[{"id":55,"name":"5opka"}]}
                    ]}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        store.openTarget("artist-tracks:55", "5opka")
        val settled = store.state.first { !it.listPage.loading && it.listPage.tracks.size == 2 }
        assertEquals("artist-tracks:55", settled.listPage.target)
        assertEquals("5opka", settled.listPage.title)
        assertEquals("2 трека", settled.listPage.subtitle)
        assertEquals(listOf("avatars.yandex.net/artist55/%%"), settled.listPage.covers)
        api.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun recordSearchClickUpdatesLocalHistoryAndSendsFeedback() = runTest {
        var feedbackBody: String? = null
        var feedbackPath: String? = null
        val api = mockApi { req ->
            if (req.url.encodedPath.endsWith("/search/feedback")) {
                feedbackPath = req.url.encodedPath
                feedbackBody = (req.body as? TextContent)?.text
            }
            HttpStatusCode.OK to """{"result":"ok"}"""
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val track = Track(id = "t9", albumId = "a9", title = "Song", artists = "Band", durationMs = 180_000L)
        val artistCard = Card(title = "5opka", target = ApiTarget.artist("55"), round = true)

        store.updateSearchQuery("5opka")
        store.recordSearchClick(
            blockType = "track",
            rawId = track.id,
            clickType = "play",
            blockPosition = 0,
            position = 1,
            track = track,
        )
        store.recordSearchClick(
            blockType = "artist",
            rawId = "55",
            clickType = "navigate",
            blockPosition = 1,
            position = 0,
            card = artistCard,
        )

        assertEquals(listOf("t9"), store.state.value.search.historyTracks.map { it.id })
        assertEquals(listOf("artist:55"), store.state.value.search.historyCards.map { it.target })

        // Wait for coroutine + Ktor MockEngine to send feedback
        runCurrent()
        withContext(Dispatchers.Default) {
            repeat(50) {
                if (feedbackPath != null) return@withContext
                delay(10L)
            }
        }
        runCurrent()
        assertEquals("/search/feedback", feedbackPath)
        assertNotNull(feedbackBody)
        assertTrue(feedbackBody!!.contains("\"query\":\"5opka\""), "Body: $feedbackBody")
        assertTrue(feedbackBody!!.contains("\"clientNow\":"), "Expected clientNow in feedback body: $feedbackBody")
        api.close()
    }

    @Test
    fun shellOverlayArtistPageListPageFullscreenAndNavbarRenderCleanly() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = mockApi { HttpStatusCode.OK to """{"result":{}}""" }
        val store = AppStore(api = api, scope = scope)
        val sampleTrack = Track(id = "t1", albumId = "a1", title = "назад в кресты", artists = "dabbackwood", durationMs = 180_000L)

        // 1. AppShell with TrackInfoSidePanel overlay on both normal page and WavePage
        for (route in listOf(AppRoute.Collection, AppRoute.Wave)) {
            val uiState = AppUiState(
                route = route,
                player = PlayerUiState(queue = listOf(sampleTrack), index = 0, isWaveQueue = true, positionSec = 45f),
                trackInfoPanel = TrackInfoPanelUiState(track = sampleTrack),
                wave = WaveUiState(wheel = listOf(WheelItem(name = "Любимое", seeds = listOf("user:onyourwave")))),
            )
            val scene = ImageComposeScene(width = 1200, height = 780, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        AppShell(
                            state = uiState,
                            store = store,
                            onLogout = {},
                            pageContent = { narrow ->
                                if (route is AppRoute.Wave) {
                                    WavePage(uiState, store, narrow)
                                } else {
                                    ListPage(
                                        uiState.copy(
                                            listPage = ListPageUiState(
                                                target = "artist-tracks:55",
                                                title = "5opka",
                                                subtitle = "99 треков",
                                                tracks = listOf(sampleTrack),
                                            ),
                                        ),
                                        store,
                                        narrow,
                                    )
                                }
                            },
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(1200, img.width)
            } finally {
                scene.close()
            }
        }

        // 2. ArtistPage with buttons, listeners pill, and new release with date+type
        val artistState = AppUiState(
            route = AppRoute.Artist("17"),
            artistPage = ArtistPageUiState(
                id = "17",
                data = ArtistFull(
                    id = "17",
                    name = "17 SEVENTEEN",
                    listeners = 193_748L,
                    popular = listOf(sampleTrack),
                    release = Card(
                        title = "Новый трек",
                        subtitle = "17 SEVENTEEN",
                        year = "14 марта 2026 г. · Сингл",
                        target = ApiTarget.album("99"),
                    ),
                ),
            ),
        )
        val artistScene = ImageComposeScene(width = 1100, height = 800, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    ArtistPage(state = artistState, store = store, narrow = false)
                }
            }
        }
        try {
            assertEquals(1100, artistScene.render().width)
        } finally {
            artistScene.close()
        }

        // 3. FullscreenPlayer with shuffle hidden (wave queue) vs shown
        for (isWave in listOf(true, false)) {
            val fsScene = ImageComposeScene(width = 1100, height = 800, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        FullscreenPlayer(
                            player = PlayerUiState(
                                queue = listOf(sampleTrack, sampleTrack.copy(id = "t2")),
                                index = 0,
                                isWaveQueue = isWave,
                                fullscreenOpen = true,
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
            try {
                // Hover over cover to show transport buttons overlay
                fsScene.sendPointerEvent(PointerEventType.Move, Offset(550f, 360f))
                assertEquals(1100, fsScene.render(nanoTime = 300_000_000L).width)
            } finally {
                fsScene.close()
            }
        }

        // 4. DesktopNavbar pin direct unpin renders cleanly
        var unpinned: Pin? = null
        val navScene = ImageComposeScene(width = 240, height = 600, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    DesktopNavbar(
                        currentRoute = AppRoute.Wave,
                        collapsed = false,
                        pins = listOf(Pin(title = "Любимое", subtitle = "Плейлист", target = "playlist:1:3")),
                        accountName = "User",
                        accountLogin = "u",
                        avatarUrl = null,
                        hasPlus = true,
                        darkTheme = true,
                        onSelectRoute = {},
                        onToggleCollapse = {},
                        onOpenPin = {},
                        onUnpinPin = { unpinned = it },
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
            navScene.render()
            assertNull(unpinned)
        } finally {
            navScene.close()
        }

        scope.cancel()
        api.close()
    }
}
