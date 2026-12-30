package com.yawave.app.ui.state

import androidx.compose.ui.unit.dp
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.LandingParser
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.YnisonPlaying
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.resolveCoverDecodePx
import com.yawave.app.ui.components.resolveEffectiveCoverPx
import com.yawave.app.ui.screens.computeWaveDesktopLayout
import com.yawave.app.ui.screens.newReleaseCardWidth
import com.yawave.app.ui.screens.newReleaseCircleSize
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class FifteenFeatureFixesTest {

    private fun mockApi(handler: (String) -> Pair<HttpStatusCode, String>): YaMusicApi {
        val engine = MockEngine { request ->
            val (status, body) = handler(request.url.encodedPath)
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        return YaMusicApi(client = HttpClient(engine))
    }

    private class InMemorySettingsStorage(var saved: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        override fun load(): PersistedSettings = saved
        override fun save(settings: PersistedSettings) {
            saved = settings.normalized()
        }
    }

    @Test
    fun customYandexPagesAreParsedAndRoutedOrOpenedInBrowser() = runTest {
        // 1. SPECIAL block with internal /landing/year-2026 maps to internal landing target
        val specialInternal = Json.parseToJsonElement(
            """
            {
              "title": "Итоги года 2026",
              "subtitle": "Ваши главные треки",
              "buttonTitle": "Смотреть",
              "action": { "weblink": "/landing/year-2026" }
            }
            """.trimIndent(),
        )
        val parsedSpecial = LandingParser.parseBlock("SPECIAL", specialInternal)
        assertEquals("landing:year-2026", parsedSpecial.target)
        assertEquals("Итоги года 2026", parsedSpecial.banner?.title)

        // 2. Unknown custom block with weblink becomes a Banner instead of being dropped
        val customYearBlock = Json.parseToJsonElement(
            """
            {
              "title": "Распаковано 2026",
              "subtitle": "Итоги прослушиваний",
              "buttonTitle": "Открыть",
              "imageUrl": "avatars.yandex.net/get-music-misc/1/%%",
              "action": { "weblink": "/webview?url=https%3A%2F%2Fmusic.yandex.ru%2Frewind%2F2026" }
            }
            """.trimIndent(),
        )
        val parsedCustom = LandingParser.parseBlock("YEAR_RESULTS_BANNER", customYearBlock)
        assertNotNull(parsedCustom.banner)
        assertEquals("https://music.yandex.ru/rewind/2026", parsedCustom.banner.url)

        // 3. Unknown custom item inside items array is preserved as LCard
        val customItemsBlock = Json.parseToJsonElement(
            """
            {
              "items": [
                {
                  "type": "custom_promo_item",
                  "data": {
                    "title": "Итоги 2026",
                    "subtitle": "Спецпроект",
                    "imageUrl": "avatars.yandex.net/get-music-misc/2/%%",
                    "action": { "weblink": "https://music.yandex.ru/landing/rewind-2026" }
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        val parsedItems = LandingParser.parseBlock("CUSTOM_PROMOS", customItemsBlock)
        assertEquals(1, parsedItems.cards.size)
        assertEquals("landing:rewind-2026", parsedItems.cards.single().target)

        // 4. AppStore.openTarget routes internal music.yandex.ru URLs in-app and external web pages via urlOpener
        val openedUrls = mutableListOf<String>()
        val api = mockApi { HttpStatusCode.OK to """{"result":{}}""" }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            urlOpener = { u ->
                openedUrls += u
                true
            },
        )
        store.openTarget("url:https://music.yandex.ru/landing/year-2026", "Итоги 2026")
        val landingRoute = assertIs<AppRoute.Landing>(store.state.value.route)
        assertEquals("year-2026", landingRoute.skeletonId)
        assertTrue(openedUrls.isEmpty())

        store.openTarget("url:https://music.yandex.ru/rewind/2026", "Итоги 2026")
        assertEquals(listOf("https://music.yandex.ru/rewind/2026"), openedUrls)
        // Must NOT navigate to broken ListPage
        assertIs<AppRoute.Landing>(store.state.value.route)

        store.openTarget("post:year-2026-editorial", "Пост")
        assertEquals("https://music.yandex.ru/post/year-2026-editorial", openedUrls.last())
        api.close()
    }

    @Test
    fun newReleaseCardSizesAreEnlarged() {
        assertTrue(newReleaseCardWidth(narrow = false) >= 340.dp)
        assertTrue(newReleaseCircleSize(narrow = false) >= 270.dp)
        assertTrue(newReleaseCardWidth(narrow = true) >= 280.dp)
        assertTrue(newReleaseCircleSize(narrow = true) >= 220.dp)
    }

    @Test
    fun coverPxResolverPreventsPixelationAcrossDensities() {
        assertEquals(200, resolveEffectiveCoverPx(size = 40.dp, density = 1f, requestPx = 100))
        assertEquals(400, resolveEffectiveCoverPx(size = 186.dp, density = 1f, requestPx = 400))
        assertEquals(372, resolveEffectiveCoverPx(size = 186.dp, density = 2f, requestPx = 300))
        assertEquals(800, resolveEffectiveCoverPx(size = 400.dp, density = 2f, requestPx = 600))
        assertEquals(200, resolveEffectiveCoverPx(size = 48.dp, density = 3f, requestPx = 200))
        assertEquals(480, resolveEffectiveCoverPx(size = 160.dp, density = 3f, requestPx = 200))
        assertEquals(1000, resolveEffectiveCoverPx(size = 400.dp, density = 3f, requestPx = 600))
    }

    @Test
    fun coverDecodePxPreservesSharpResolutionAcrossSizesAndDensities() {
        // Tiny covers clamp at 48px floor
        assertEquals(48, resolveCoverDecodePx(size = 24.dp, density = 1f, requestPx = 100))

        // Small track rows (40.dp, requestPx = 100) pre-downscale cleanly with density-aware oversampling
        assertEquals(80, resolveCoverDecodePx(size = 40.dp, density = 1f, requestPx = 100))
        assertEquals(90, resolveCoverDecodePx(size = 40.dp, density = 1.5f, requestPx = 100))
        assertEquals(80, resolveCoverDecodePx(size = 40.dp, density = 2f, requestPx = 100))
        assertEquals(120, resolveCoverDecodePx(size = 40.dp, density = 3f, requestPx = 100))

        // Artist rows (62.dp, requestPx = 200)
        assertEquals(124, resolveCoverDecodePx(size = 62.dp, density = 1f, requestPx = 200))
        assertEquals(124, resolveCoverDecodePx(size = 62.dp, density = 2f, requestPx = 200))
        assertEquals(186, resolveCoverDecodePx(size = 62.dp, density = 3f, requestPx = 200))

        // Album cards (186.dp, requestPx = 300) respect effective cap and HiDPI scaling
        assertEquals(300, resolveCoverDecodePx(size = 186.dp, density = 1f, requestPx = 300))
        assertEquals(372, resolveCoverDecodePx(size = 186.dp, density = 2f, requestPx = 300))
        assertEquals(558, resolveCoverDecodePx(size = 186.dp, density = 3f, requestPx = 300))

        // Caps at 1000px for large HiDPI covers
        assertEquals(1000, resolveCoverDecodePx(size = 400.dp, density = 3f, requestPx = 600))

        // Unsized covers fall back to resolveEffectiveCoverPx
        assertEquals(300, resolveCoverDecodePx(size = null, density = 1f, requestPx = 200))
    }

    @Test
    fun waveDesktopLayoutKeepsAllButtonsInsideShortWindows() {
        for (h in listOf(420.dp, 480.dp, 540.dp, 620.dp, 800.dp)) {
            val layout = computeWaveDesktopLayout(maxHeight = h, canPinWave = true)
            assertTrue(layout.headerY >= 0.dp, "headerY >= 0 at $h")
            assertTrue(layout.titleTop > layout.headerY, "titleTop > headerY at $h")
            assertTrue(layout.coverY >= layout.titleTop, "coverY >= titleTop at $h")
            assertTrue(layout.pillY > layout.coverY, "pillY > coverY at $h")
            assertTrue(layout.transportY > layout.pillY, "transportY > pillY at $h")
            assertTrue(layout.tuneY > layout.transportY, "tuneY > transportY at $h")
            assertTrue(layout.tuneY + 38.dp <= h, "tune pill fits inside $h (tuneY=${layout.tuneY})")
        }
    }

    @Test
    fun playlistModifiedLabelFormatsUtcAndLocalTimestamps() {
        assertEquals("Обновлён 10 апреля 2026, 17:25", Fmt.playlistModifiedLabel("2026-04-10T14:25:00+00:00"))
        assertEquals("Обновлён 11 апреля 2026, 01:15", Fmt.playlistModifiedLabel("2026-04-10T22:15:00Z"))
        assertEquals("Обновлён 10 апреля 2026, 14:25", Fmt.playlistModifiedLabel("2026-04-10T14:25:00+03:00"))
        assertEquals("Обновлён 10 апреля 2026", Fmt.playlistModifiedLabel("2026-04-10"))
        assertEquals("", Fmt.playlistModifiedLabel(""))
        assertEquals("", Fmt.playlistModifiedLabel("invalid"))
    }

    @Test
    fun startupRestoresSavedQueueAndWaveOrAlbumSource() = runTest {
        val t1 = Track(id = "t1", albumId = "a1", title = "One", artists = "Art", durationMs = 200_000L)
        val t2 = Track(id = "t2", albumId = "a1", title = "Two", artists = "Art", durationMs = 210_000L)
        val storage = InMemorySettingsStorage(
            PersistedSettings(
                lastTrack = PersistedTrack.fromTrack(t2),
                lastQueue = listOf(PersistedTrack.fromTrack(t1), PersistedTrack.fromTrack(t2)),
                lastQueueIndex = 1,
                lastPositionSec = 42f,
                lastSourceTitle = "Бодрое утро",
                lastSourceHeader = "Моя волна",
                lastSourceTarget = "station:mood:energetic",
                lastIsWaveQueue = true,
                lastWaveStation = "mood:energetic",
                shuffle = true,
            ),
        )
        val api = mockApi { HttpStatusCode.OK to """{"result":{}}""" }
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)
        val p = store.state.value.player
        assertEquals(2, p.queue.size)
        assertEquals(1, p.index)
        assertEquals("t2", p.currentTrack?.id)
        assertEquals("Бодрое утро", p.sourceTitle)
        assertEquals("Моя волна", p.sourceHeader)
        assertTrue(p.isWaveQueue)
        assertFalse(p.shuffle, "Shuffle must be off when restored queue is a wave")
        assertEquals("mood:energetic", store.state.value.wave.activeStation)

        // Shuffle toggle is blocked while wave is playing
        store.toggleShuffle()
        assertFalse(store.state.value.player.shuffle)

        // Switching to a regular album queue enables shuffle toggling again
        store.playQueue(listOf(t1, t2), startIndex = 0, sourceTitle = "Album X", sourceHeader = "Альбом", sourceTarget = "album:a1")
        assertFalse(store.state.value.player.isWaveQueue)
        assertEquals("Альбом", store.state.value.player.sourceHeader)
        assertEquals("album:a1", store.state.value.player.sourceTarget)
        store.toggleShuffle()
        assertTrue(store.state.value.player.shuffle)
        api.close()
    }

    @Test
    fun ynisonRestorePreservesWaveAndAlbumSources() = runTest {
        val api = mockApi { path ->
            when {
                path.endsWith("/tracks") -> HttpStatusCode.OK to """
                    {"result":[{"id":"tr1","title":"Song 1","durationMs":180000,"albums":[{"id":55,"title":"My Album"}]}]}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val waveStore = AppStore(
            api = api,
            scope = backgroundScope,
            ynisonFetcher = {
                YnisonPlaying(
                    entityType = "RADIO",
                    entityId = "user:onyourwave",
                    trackIds = listOf("tr1"),
                    index = 0,
                    progressMs = 15_000L,
                    timestampMs = 9_999L,
                )
            },
        )
        waveStore.bootstrap()
        val waveSettled = waveStore.state.first { it.player.currentTrack?.id == "tr1" }
        assertTrue(waveSettled.player.isWaveQueue)
        assertEquals("Моя волна", waveSettled.player.sourceHeader)
        assertEquals("user:onyourwave", waveSettled.wave.activeStation)

        val albumStore = AppStore(
            api = api,
            scope = backgroundScope,
            ynisonFetcher = {
                YnisonPlaying(
                    entityType = "ALBUM",
                    entityId = "55",
                    trackIds = listOf("tr1"),
                    index = 0,
                    progressMs = 10_000L,
                    timestampMs = 9_999L,
                )
            },
        )
        albumStore.bootstrap()
        val albumSettled = albumStore.state.first { it.player.currentTrack?.id == "tr1" }
        assertFalse(albumSettled.player.isWaveQueue)
        assertEquals("Альбом", albumSettled.player.sourceHeader)
        assertEquals("My Album", albumSettled.player.sourceTitle)
        assertEquals("album:55", albumSettled.player.sourceTarget)
        api.close()
    }

    @Test
    fun trackTitleClickOpensAlbumFirstThenTrackInfoSidePanelWhenAlbumAlreadyOpen() = runTest {
        val api = mockApi { path ->
            when {
                path.contains("/albums/77/with-tracks") -> HttpStatusCode.OK to """
                    {"result":{"id":77,"title":"sexyswag","year":2025,"volumes":[[{"id":"t1","title":"так похуй","durationMs":150000}]]}}
                """.trimIndent()
                path.contains("/tracks/t1/similar") -> HttpStatusCode.OK to """
                    {"result":{"similarTracks":[{"id":"sim1","title":"летняя","durationMs":149000}]}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val track = Track(id = "t1", albumId = "77", title = "так похуй", albumTitle = "sexyswag", durationMs = 150_000L)

        // First click when not on album -> opens the album
        store.onTrackTitleClick(track)
        val route = assertIs<AppRoute.ListPage>(store.state.value.route)
        assertEquals(ApiTarget.album("77"), route.target)
        assertNull(store.state.value.trackInfoPanel)

        // Second click while already on album:77 -> opens right side TrackInfoPanel
        store.onTrackTitleClick(track)
        val panelState = store.state.first { it.trackInfoPanel != null && !it.trackInfoPanel.loading }
        val panel = assertNotNull(panelState.trackInfoPanel)
        assertEquals("t1", panel.track.id)
        assertEquals("sexyswag", panel.album?.title)
        assertEquals(1, panel.albumTrackCount)
        assertEquals(1, panel.similarTracks.size)
        assertEquals("sim1", panel.similarTracks.first().id)

        // Closing side panel clears it
        store.closeTrackInfoPanel()
        assertNull(store.state.value.trackInfoPanel)

        // Track without albumId opens side panel directly
        val noAlbumTrack = Track(id = "t2", albumId = null, title = "Single No Album")
        store.onTrackTitleClick(noAlbumTrack)
        assertEquals("t2", store.state.value.trackInfoPanel?.track?.id)
        api.close()
    }

    @Test
    fun startupRestoresAndExpandsFullPlaylistQueueEvenWhenPlaying() = runTest {
        val fullTracks = (1..10).map { i ->
            Track(id = "p$i", albumId = "a1", title = "Song $i", artists = "Artist", durationMs = 180_000L)
        }
        val persistedPartial = fullTracks.subList(1, 4) // Only 3 tracks saved around current track p3
        val storage = InMemorySettingsStorage(
            PersistedSettings(
                lastTrack = PersistedTrack.fromTrack(fullTracks[2]),
                lastQueue = persistedPartial.map(PersistedTrack::fromTrack),
                lastQueueIndex = 1, // p3 inside partial window
                lastPositionSec = 25f,
                lastSourceTitle = "My Big Playlist",
                lastSourceHeader = "Плейлист",
                lastSourceTarget = "playlist:42:7",
                lastIsWaveQueue = false,
            ),
        )
        val tracksJson = fullTracks.joinToString(",") { t ->
            """{"track":{"id":"${t.id}","title":"${t.title}","durationMs":${t.durationMs},"albums":[{"id":1,"title":"Alb"}]}}"""
        }
        val api = mockApi { path ->
            when {
                path.contains("/users/42/playlists/7") -> HttpStatusCode.OK to """
                    {"result":{"uid":42,"kind":7,"title":"My Big Playlist","tracks":[$tracksJson]}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)
        assertEquals(3, store.state.value.player.queue.size)
        assertEquals("p3", store.state.value.player.currentTrack?.id)

        // Even if the user immediately hits Play before bootstrap expansion finishes,
        // the full 10-track playlist must still load and keep p3 as the active track.
        store.togglePlayPause()
        store.bootstrap()
        val expanded = store.state.first { it.player.queue.size == 10 }
        assertEquals(10, expanded.player.queue.size)
        assertEquals(2, expanded.player.index)
        assertEquals("p3", expanded.player.currentTrack?.id)
        api.close()
    }

    @Test
    fun playerBlurredBgAndV2StageStyleStayIndependent() = runTest {
        val storage = InMemorySettingsStorage(
            PersistedSettings(
                devNewFullscreenPlayer = true,
                playerBlurredBg = false,
                fullscreenV2StageStyle = com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.FluidGlass.storageKey,
            ),
        )
        val api = mockApi { HttpStatusCode.OK to """{"result":{}}""" }
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)

        // Initial values load independently from persisted settings
        assertFalse(store.state.value.playerBlurredBg)
        assertEquals(
            com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.FluidGlass,
            store.state.value.fullscreenV2Settings.stageStyle,
        )
        assertEquals(125, store.state.value.fullscreenV2Settings.playerScalePercent)
        assertTrue(store.state.value.fullscreenV2Settings.hideControlsBackdrop)
        assertFalse(store.state.value.fullscreenV2Settings.controlsProgressiveBlur)

        // Changing playerBlurredBg does not alter V2 stageStyle
        store.setPlayerBlurredBg(true)
        assertTrue(store.state.value.playerBlurredBg)
        assertEquals(
            com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.FluidGlass,
            store.state.value.fullscreenV2Settings.stageStyle,
        )

        // Switching V2 stageStyle to Cinematic does not alter playerBlurredBg
        store.setFullscreenV2StageStyle(com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.Cinematic)
        assertTrue(store.state.value.playerBlurredBg)
        assertEquals(
            com.yawave.app.ui.shell.v2.FullscreenV2StageStyle.Cinematic,
            store.state.value.fullscreenV2Settings.stageStyle,
        )
        api.close()
    }

    @Test
    fun spinCoverTransitionStyleRequiresDevFullscreenCoverSpinFlag() = runTest {
        val storage = InMemorySettingsStorage(
            PersistedSettings(
                devFullscreenCoverSpin = false,
                coverTransitionStyle = com.yawave.app.ui.shell.CoverTransitionStyle.Spin.storageKey,
            ),
        )
        val api = mockApi { HttpStatusCode.OK to """{"result":{}}""" }
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)

        // Initial load coerces Spin -> DepthDissolve when dev flag is off
        assertEquals(
            com.yawave.app.ui.shell.CoverTransitionStyle.DepthDissolve,
            store.state.value.coverTransitionStyle,
        )

        // Attempting to select Spin while flag is off stays DepthDissolve
        store.setCoverTransitionStyle(com.yawave.app.ui.shell.CoverTransitionStyle.Spin)
        assertEquals(
            com.yawave.app.ui.shell.CoverTransitionStyle.DepthDissolve,
            store.state.value.coverTransitionStyle,
        )

        // Enabling dev flag allows Spin
        store.setDevFullscreenCoverSpin(true)
        store.setCoverTransitionStyle(com.yawave.app.ui.shell.CoverTransitionStyle.Spin)
        assertEquals(
            com.yawave.app.ui.shell.CoverTransitionStyle.Spin,
            store.state.value.coverTransitionStyle,
        )

        // Disabling dev flag resets Spin back to DepthDissolve
        store.setDevFullscreenCoverSpin(false)
        assertEquals(
            com.yawave.app.ui.shell.CoverTransitionStyle.DepthDissolve,
            store.state.value.coverTransitionStyle,
        )
        api.close()
    }
}
