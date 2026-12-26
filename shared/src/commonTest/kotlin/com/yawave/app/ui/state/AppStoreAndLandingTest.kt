package com.yawave.app.ui.state

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yawave.app.network.LandingParser
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.likedClips
import com.yawave.app.network.model.Banner
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.newReleases
import com.yawave.app.ui.screens.WAVE_PILL_HEIGHT
import com.yawave.app.ui.screens.chartProgressFromTrend
import com.yawave.app.ui.screens.darkenForWhiteText
import com.yawave.app.ui.screens.hasLandingBlockContent
import com.yawave.app.ui.screens.isMixLandingBlock
import com.yawave.app.ui.screens.isNewReleaseLandingBlock
import com.yawave.app.ui.screens.isWaveLandingBlock
import com.yawave.app.ui.screens.resolveBannerTarget
import com.yawave.app.ui.screens.resolveLandingBlockCards
import com.yawave.app.ui.screens.resolveWavePillBackgroundColor
import com.yawave.app.ui.screens.resolveWavePillTitleColor
import com.yawave.app.ui.screens.shouldShowFallbackLikesAndHistory
import com.yawave.app.ui.screens.toComposeColor
import com.yawave.app.ui.screens.wavePillWidth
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class AppStoreAndLandingTest {

    private fun mockApi(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
        onRequest: (String) -> String = { """{"result":{}}""" },
    ): YaMusicApi {
        val engine = MockEngine.create {
            if (dispatcher != null) this.dispatcher = dispatcher
            addHandler { req ->
                val body = onRequest(req.url.encodedPath)
                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    private fun sampleTrack(id: String, durationMs: Long = 180_000L): Track =
        Track(id = id, title = "Track $id", artists = "Artist $id", durationMs = durationMs)

    @Test
    fun playNextInQueueOnEmptyQueueStartsPlaybackAndTicker() = runTest {
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope)
        val t1 = sampleTrack("1", durationMs = 10_000L)

        store.playNextInQueue(t1)
        runCurrent()

        assertEquals(listOf(t1), store.state.value.player.queue)
        assertEquals(0, store.state.value.player.index)
        assertTrue(store.state.value.player.isPlaying)

        // Ticker should advance positionSec
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue(store.playbackPositionSec.value >= 1.0f, "Expected ticker to advance positionSec")
        api.close()
    }

    @Test
    fun shuffleAndRepeatModesWorkCorrectly() = runTest {
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope)
        val tracks = (1..5).map { sampleTrack("$it") }

        store.playQueue(tracks, startIndex = 0)
        runCurrent()

        // Normal next goes 0 -> 1
        store.nextTrack()
        assertEquals(1, store.state.value.player.index)

        // Repeat One stays on 1
        store.cycleRepeat() // Off -> All
        store.cycleRepeat() // All -> One
        assertEquals(RepeatMode.One, store.state.value.player.repeatMode)
        store.nextTrack()
        assertEquals(1, store.state.value.player.index)

        // Repeat Off + Shuffle moves to a different index != current
        store.cycleRepeat() // One -> Off
        store.toggleShuffle()
        assertTrue(store.state.value.player.shuffle)
        val before = store.state.value.player.index
        store.nextTrack()
        assertNotEquals(before, store.state.value.player.index)
        api.close()
    }

    @Test
    fun defaultAudioQualityIsOptimal() {
        val api = mockApi()
        try {
            assertEquals(1, PersistedSettings().audioQuality)
            assertEquals(1, AppUiState().audioQuality)
            assertEquals(1, api.quality)
        } finally {
            api.close()
        }
    }

    @Test
    fun setQualityUpdatesReactiveUiStateAndApi() = runTest {
        val api = mockApi()
        val plusAccount = AccountStatusResult(account = AccountInfo(uid = 1L), plus = PlusInfo(hasPlus = true))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = plusAccount)

        store.setQuality(2)
        assertEquals(2, store.state.value.audioQuality)
        assertEquals(2, api.quality)

        // Clamping out-of-range values
        store.setQuality(99)
        assertEquals(2, store.state.value.audioQuality)
        store.setQuality(-5)
        assertEquals(0, store.state.value.audioQuality)
        api.close()
    }

    @Test
    fun openTargetWithWaveSeedStartsWaveSessionWithThatSeed() = runTest {
        val requestedPaths = mutableListOf<String>()
        val api = mockApi(dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            requestedPaths += path
            """{"result":{"radioSessionId":"sess-1","sequence":[]}}"""
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.openTarget("wave:mood:happy", "Бодрое настроение")
        runCurrent()

        assertEquals(AppRoute.Wave, store.state.value.route)
        assertTrue(
            requestedPaths.any { it.contains("rotor/session/new") },
            "Expected waveSession request, got: $requestedPaths",
        )
        api.close()
    }

    @Test
    fun malformedPlaylistTargetDoesNotStayStuckLoading() = runTest {
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope)

        store.openTarget("playlist:malformed-no-kind", "Bad")
        runCurrent()

        assertFalse(store.state.value.listPage.loading)
        assertNotNull(store.state.value.listPage.error)
        api.close()
    }

    @Test
    fun landingBlockContentAndMultiTabResolutionWork() {
        val emptyBlock = LBlock()
        assertFalse(hasLandingBlockContent(emptyBlock))
        assertTrue(resolveLandingBlockCards(emptyBlock, 0).isEmpty())

        val emptyTabsBlock = LBlock(tabs = listOf(Triple("Tab 1", null, emptyList())))
        assertFalse(hasLandingBlockContent(emptyTabsBlock))

        val cardA = LCard(title = "A", target = "album:1")
        val cardB = LCard(title = "B", target = "album:2")
        val multiTabBlock = LBlock(
            tabs = listOf(
                Triple("Популярное", null, listOf(cardA)),
                Triple("Новое", null, listOf(cardB)),
            ),
        )
        assertTrue(hasLandingBlockContent(multiTabBlock))
        assertEquals(listOf(cardA), resolveLandingBlockCards(multiTabBlock, 0))
        assertEquals(listOf(cardB), resolveLandingBlockCards(multiTabBlock, 1))
        // Out-of-bounds tab index clamps cleanly
        assertEquals(listOf(cardB), resolveLandingBlockCards(multiTabBlock, 99))

        val bannerBlock = LBlock(banner = Banner(title = "Promo"))
        assertTrue(hasLandingBlockContent(bannerBlock))
    }

    @Test
    fun landingHelpersHandleChartTrendsBannersWaveDetectionAndFallbackLikes() {
        assertEquals("same", chartProgressFromTrend(1))
        assertEquals("up", chartProgressFromTrend(2))
        assertEquals("down", chartProgressFromTrend(3))
        assertEquals("new", chartProgressFromTrend(4))
        assertEquals(null, chartProgressFromTrend(0))
        assertEquals(null, chartProgressFromTrend(99))

        assertEquals(
            "playlist:1:2",
            resolveBannerTarget(LBlock(target = "playlist:1:2", banner = Banner(url = "https://music.yandex.ru/x"))),
        )
        assertEquals(
            "url:https://music.yandex.ru/promo",
            resolveBannerTarget(LBlock(banner = Banner(url = "https://music.yandex.ru/promo"))),
        )
        assertEquals(
            "url:https://music.yandex.ru/promo",
            resolveBannerTarget(LBlock(banner = Banner(url = "url:https://music.yandex.ru/promo"))),
        )
        assertEquals(null, resolveBannerTarget(LBlock(banner = Banner(title = "No link"))))

        val waveWithCover = LCard(title = "Бег", covers = listOf("avatars.yandex.net/bg/%%"), target = "station:activity:run")
        assertTrue(isWaveLandingBlock(BlockDef(id = "1", kind = "SETS_BY_WAVES", title = "AI", desc = ""), waveWithCover))
        assertTrue(isWaveLandingBlock(BlockDef(id = "2", kind = "WAVES", title = "Больше открытий", desc = ""), waveWithCover))
        assertTrue(isWaveLandingBlock(BlockDef(id = "3", kind = "CUSTOM", title = "", desc = ""), LCard(target = "wave:mood:fun")))
        assertFalse(isWaveLandingBlock(BlockDef(id = "4", kind = "ALBUMS", title = "", desc = ""), LCard(target = "album:123")))

        assertTrue(isNewReleaseLandingBlock(BlockDef(id = "nr", kind = "NEW_RELEASES", title = "", desc = "")))
        assertTrue(isNewReleaseLandingBlock(BlockDef(id = "enr", kind = "EDITORIAL_NEW_RELEASES", title = "", desc = "")))
        assertFalse(isNewReleaseLandingBlock(BlockDef(id = "pl", kind = "PLAYLISTS", title = "", desc = "")))

        assertTrue(isMixLandingBlock(BlockDef(id = "m", kind = "MIXES", title = "", desc = "")))
        assertFalse(isMixLandingBlock(BlockDef(id = "pl", kind = "PLAYLISTS", title = "", desc = "")))

        val noLikesBlocks = listOf(BlockDef(id = "nr", kind = "NEW_RELEASES", title = "", desc = ""))
        val withLikesBlocks = listOf(BlockDef(id = "lh", kind = "LIKES_AND_HISTORY", title = "", desc = ""))
        assertTrue(shouldShowFallbackLikesAndHistory("main", 0, noLikesBlocks))
        assertFalse(shouldShowFallbackLikesAndHistory("main", 1, noLikesBlocks))
        assertFalse(shouldShowFallbackLikesAndHistory("main", 0, withLikesBlocks))
        assertFalse(shouldShowFallbackLikesAndHistory("concerts", 0, noLikesBlocks))

        val dark = RgbColor(30, 30, 30).toComposeColor()
        assertEquals(dark, darkenForWhiteText(dark))
        val bright = RgbColor(255, 255, 255).toComposeColor()
        val darkened = darkenForWhiteText(bright)
        assertTrue(darkened.red < 0.6f && darkened.green < 0.6f && darkened.blue < 0.6f)

        // Wave pill dimensions and colors match yamusic-rs / original
        assertEquals(64.dp, WAVE_PILL_HEIGHT)
        assertEquals(321.dp, wavePillWidth(narrow = false))
        assertEquals(276.dp, wavePillWidth(narrow = true))
        val customFg = Color(0xFFD8D4FF)
        assertEquals(Color.White, resolveWavePillTitleColor(isNeuro = false, fgColor = customFg))
        assertEquals(customFg, resolveWavePillTitleColor(isNeuro = true, fgColor = customFg))
        val bgRgb = RgbColor(125, 118, 178)
        assertEquals(bgRgb.toComposeColor(), resolveWavePillBackgroundColor(LCard(title = "Энергичное", bg = bgRgb)))
        assertEquals(
            resolveWavePillBackgroundColor(LCard(title = "Энергичное")),
            resolveWavePillBackgroundColor(LCard(title = "Энергичное")),
        )
        // hashCode() == Int.MIN_VALUE must not throw IndexOutOfBoundsException
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        assertTrue(resolveWavePillBackgroundColor(LCard(title = "polygenelubricants")).alpha == 1f)
    }

    @Test
    fun trendsUsesMainSkeletonAndConcertsUsesConcertsFeed() = runTest {
        val requestedPaths = mutableListOf<String>()
        val concertsJson = buildString {
            append("""{"result":{"concerts":[""")
            for (i in 1..7) {
                if (i > 1) append(',')
                append("""{"id":"c$i","concertTitle":"Concert $i","city":"Москва","datetime":"2026-06-0${i}T19:00:00+03:00"}""")
            }
            append("""]}}""")
        }
        val api = mockApi { path ->
            requestedPaths += path
            when {
                path.startsWith("/landing/skeleton/main") ->
                    """{"result":{"title":"Для вас и Тренды","blocks":[]}}"""
                path.startsWith("/concerts/feed") -> concertsJson
                else -> """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.navigate(AppRoute.Trends)
        store.state.first { it.landings["main"]?.loading == false }
        assertTrue(
            requestedPaths.any { it.startsWith("/landing/skeleton/main") },
            "Expected /landing/skeleton/main request, got: $requestedPaths, landing=${store.state.value.landings["main"]}",
        )
        assertFalse(
            requestedPaths.any { it.contains("/landing/skeleton/trends") },
            "Must not request /landing/skeleton/trends",
        )
        assertNotNull(store.state.value.landings["main"]?.skeleton)

        store.navigate(AppRoute.Concerts)
        store.state.first { it.landings["concerts"]?.loading == false }
        assertTrue(
            requestedPaths.any { it.startsWith("/concerts/feed") },
            "Expected /concerts/feed request, got: $requestedPaths",
        )
        assertFalse(
            requestedPaths.any { it.contains("/landing/skeleton/concerts") },
            "Must not request /landing/skeleton/concerts",
        )
        val concertsState = store.state.value.landings["concerts"]
        assertNotNull(concertsState?.skeleton)
        assertEquals(5, concertsState.blocks["CONCERTS_BIG"]?.cards?.size)
        assertEquals(2, concertsState.blocks["CONCERTS_GRID"]?.cards?.size)
        api.close()
    }

    @Test
    fun settingsThemeModeSidebarTogglesAndPersistenceRoundTrip() = runTest {
        var saved: PersistedSettings? = null
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = saved ?: PersistedSettings()
            override fun save(settings: PersistedSettings) {
                saved = settings
            }
        }
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)

        store.setThemeMode(ThemeMode.System)
        store.setHideNavConcerts(true)
        store.setCrossfade(true)
        store.setCrossfadeSecs(99)
        store.setLessAi(true)
        store.setNormalizeVolume(true)

        assertEquals(ThemeMode.System, store.state.value.themeMode)
        assertTrue(store.state.value.hideNavConcerts)
        assertTrue(store.state.value.crossfade)
        assertEquals(10, store.state.value.crossfadeSecs)
        assertTrue(store.state.value.lessAi)
        assertTrue(store.state.value.normalizeVolume)

        val encoded = PersistedSettings.encode(saved!!)
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertEquals(ThemeMode.System, decoded.parsedThemeMode())
        assertTrue(decoded.hideNavConcerts)
        assertTrue(decoded.crossfade)
        assertEquals(10, decoded.crossfadeSecs)
        assertTrue(decoded.lessAi)
        assertTrue(decoded.normalizeVolume)

        store.clearCache()
        assertEquals("Кэш очищен", store.state.value.toast)
        api.close()
    }

    @Test
    fun waveTuneOptionSelectionHandlesDuplicateEmptyAnySeedsAndActivities() = runTest {
        val waveSettingsJson = """
            {
              "result": {
                "blocks": [
                  {
                    "type": "contexts",
                    "items": [
                      {"id": {"type": "activity", "tag": "work"}, "name": "Работаю"},
                      {"id": {"type": "activity", "tag": "dance"}, "name": "Танцую"}
                    ]
                  }
                ],
                "settingRestrictions": {
                  "diversity": {
                    "name": "По характеру",
                    "possibleValues": [
                      {"name": "Любимое", "serializedSeed": "settingDiversity:favorite", "unspecified": false},
                      {"name": "Любое", "serializedSeed": "", "unspecified": true}
                    ]
                  },
                  "moodEnergy": {
                    "name": "Под настроение",
                    "possibleValues": [
                      {"name": "Весёлое", "serializedSeed": "settingMoodEnergy:fun", "unspecified": false},
                      {"name": "Любое", "serializedSeed": "", "unspecified": true}
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val lastWaveJson = """{"result":{"seeds":["user:onyourwave","settingDiversity:favorite","settingMoodEnergy:fun"]}}"""
        val sessionResp = """{"radioSessionId":"sess-1","batchId":"b-1","sequence":[]}"""

        val api = mockApi { path ->
            when {
                path.startsWith("/rotor/wave/settings") -> waveSettingsJson
                path.startsWith("/rotor/wave/last") -> lastWaveJson
                path.startsWith("/rotor/session/new") -> sessionResp
                else -> """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.loadWaveSettings()
        store.state.first { !it.wave.settingsLoading && it.wave.settingGroups.size == 3 }
        assertEquals(
            setOf("settingDiversity:favorite", "settingMoodEnergy:fun"),
            store.state.value.wave.selectedSettings,
        )

        // Clicking "Any" with empty seed in group 2 must clear only group 2
        store.selectWaveSettingOption(groupIndex = 2, optionIndex = 1)
        assertEquals(setOf("settingDiversity:favorite"), store.state.value.wave.selectedSettings)
        assertEquals("user:onyourwave", store.state.value.wave.activeStation)

        // Clicking an activity option activates that activity as the wave station
        store.selectWaveSettingOption(groupIndex = 0, optionIndex = 0)
        assertTrue("activity:work" in store.state.value.wave.selectedSettings)
        assertEquals("activity:work", store.state.value.wave.activeStation)

        // Clicking a mood option clears the activity and returns to tuned user:onyourwave
        store.selectWaveSettingOption(groupIndex = 2, optionIndex = 0)
        assertFalse("activity:work" in store.state.value.wave.selectedSettings)
        assertTrue("settingMoodEnergy:fun" in store.state.value.wave.selectedSettings)
        assertEquals("user:onyourwave", store.state.value.wave.activeStation)

        api.close()
    }

    @Test
    fun settingsSyncApiFlagsOnInitAndUpdate() = runTest {
        var saved = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = saved
            override fun save(settings: PersistedSettings) {
                saved = settings
            }
        }
        val api1 = mockApi()
        val store1 = AppStore(api = api1, scope = backgroundScope, settingsStorage = storage)
        store1.setAddToEnd(true)
        store1.setAllowExplicit(false)
        store1.setLessAi(true)

        assertTrue(api1.addToEnd)
        assertFalse(api1.allowExplicit)
        assertTrue(api1.lessAi)
        api1.close()

        val api2 = mockApi()
        AppStore(api = api2, scope = backgroundScope, settingsStorage = storage)
        assertTrue(api2.addToEnd)
        assertFalse(api2.allowExplicit)
        assertTrue(api2.lessAi)
        api2.close()
    }

    @Test
    fun openNonMusicPodcastsSelectsPodcastTabAsyncAndWhenAlreadyLoaded() = runTest {
        val api = mockApi { path ->
            if (path.contains("/landing/skeleton/non_music")) {
                """
                {
                  "result": {
                    "title": "Подкасты и книги",
                    "blocks": [
                      {
                        "type": "TABS",
                        "data": {
                          "selectedTabIndex": 0,
                          "tabs": [
                            {"id": "books", "title": "Книги", "blocks": []},
                            {"id": "podcasts", "title": "Подкасты", "blocks": []}
                          ]
                        }
                      }
                    ]
                  }
                }
                """.trimIndent()
            } else {
                """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.openNonMusicPodcasts()
        store.state.first { it.landings["non_music"]?.loading == false }

        assertEquals(AppRoute.NonMusic, store.state.value.route)
        assertEquals(1, store.state.value.landings["non_music"]?.selectedTab)

        // Switching manually to Books, then calling openNonMusicPodcasts when already loaded
        store.selectLandingTab("non_music", 0)
        assertEquals(0, store.state.value.landings["non_music"]?.selectedTab)

        store.openNonMusicPodcasts()
        assertEquals(1, store.state.value.landings["non_music"]?.selectedTab)
        api.close()
    }

    @Test
    fun likedClipsParsesDirectAndHandles404Gracefully() = runTest {
        val engine = MockEngine.create {
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path.contains("/users/404user/likes/clips") -> respond(
                        content = """{"error":{"name":"not-found","message":"Not Found"}}""",
                        status = HttpStatusCode.NotFound,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.contains("/users/123/likes/clips") -> respond(
                        content = """
                        {
                          "clips": [
                            {
                              "clipId": "101",
                              "title": "Clip One",
                              "thumbnail": "avatars.yandex.net/c1/%%",
                              "duration": 185,
                              "artists": [{"name": "Artist A"}]
                            },
                            {
                              "id": "102"
                            }
                          ],
                          "pager": {"total": 2}
                        }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.contains("/clips") -> respond(
                        content = """
                        {
                          "result": [
                            {
                              "clipId": "102",
                              "title": "Clip Two",
                              "thumbnail": "avatars.yandex.net/c2/%%",
                              "artists": [{"name": "Artist B"}]
                            }
                          ]
                        }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    else -> respond(
                        content = """{"result":{}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine))

        val emptyOn404 = api.likedClips("404user").getOrThrow()
        assertTrue(emptyOn404.isEmpty())

        val clips = api.likedClips("123").getOrThrow()
        assertEquals(2, clips.size)
        assertEquals("Clip One", clips[0].title)
        assertEquals("Artist A", clips[0].subtitle)
        assertEquals("03:05", clips[0].year)
        assertEquals("clip:101", clips[0].target)
        assertEquals("Clip Two", clips[1].title)
        assertEquals("Artist B", clips[1].subtitle)
        assertEquals("clip:102", clips[1].target)

        api.close()
    }

    @Test
    fun mobileTrailerOpensPlays30sPreviewsAutoAdvancesAndListensFull() = runTest {
        val api = mockApi(dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)) { path ->
            when {
                path.endsWith("/albums/99/trailer") -> """
                    {
                      "trailer": {
                        "title": "Трейлер альбома",
                        "tracks": [
                          {"id": "tr1", "title": "Preview 1", "durationMs": 180000},
                          {"id": "tr2", "title": "Preview 2", "durationMs": 180000}
                        ]
                      }
                    }
                """.trimIndent()
                path.endsWith("/albums/404/trailer") -> """{"trailer": {"tracks": []}}"""
                else -> """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val fullAlbumTracks = listOf(
            sampleTrack("full1", durationMs = 200_000L),
            sampleTrack("full2", durationMs = 220_000L),
        )

        // Desktop playTrailer keeps trailerSheet closed and trailerMode false
        store.playTrailer("albums/99", "Album 99")
        runCurrent()
        assertFalse(store.state.value.trailerSheet.open)
        assertFalse(store.state.value.player.trailerMode)
        assertEquals(listOf("tr1", "tr2"), store.state.value.player.queue.map { it.id })

        // Mobile trailer opens sheet and starts 30s preview mode at index 0
        store.openMobileTrailer(
            path = "albums/99",
            headerTitle = "Трейлер альбома",
            entityTitle = "HYPERPOP ATTACK",
            coverUrl = "cover.jpg",
            fullTracks = fullAlbumTracks,
            fullSourceTitle = "HYPERPOP ATTACK",
            fullSourceHeader = "Artist",
        )
        runCurrent()
        val opened = store.state.value
        assertTrue(opened.trailerSheet.open)
        assertFalse(opened.trailerSheet.loading)
        assertEquals("Трейлер альбома", opened.trailerSheet.headerTitle)
        assertEquals("HYPERPOP ATTACK", opened.trailerSheet.entityTitle)
        assertEquals(listOf("tr1", "tr2"), opened.trailerSheet.tracks.map { it.id })
        assertTrue(opened.player.trailerMode)
        assertTrue(opened.player.isPlaying)
        assertEquals(0, opened.player.index)

        // Advance 30s -> auto-advances to track 1 keeping trailerMode = true
        advanceTimeBy(TRAILER_PREVIEW_LIMIT_MS)
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertTrue(store.state.value.player.trailerMode)
        assertTrue(store.state.value.player.isPlaying)

        // Advance another 30s -> pauses at end of last trailer track
        advanceTimeBy(TRAILER_PREVIEW_LIMIT_MS)
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(30f, store.state.value.player.positionSec)

        // toggleTrailerPlayPause when paused at end of last track restarts from index 0
        store.toggleTrailerPlayPause()
        runCurrent()
        assertEquals(0, store.state.value.player.index)
        assertTrue(store.state.value.player.isPlaying)
        assertTrue(store.state.value.player.trailerMode)

        // Clicking row 1 starts track 1 from 0s in trailerMode
        store.playTrailerTrack(1)
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertEquals(0f, store.state.value.player.positionSec)
        assertTrue(store.state.value.player.isPlaying)
        assertTrue(store.state.value.player.trailerMode)

        // Listen in full closes sheet, disables trailerMode, and plays fullTracks
        store.listenFullFromTrailer()
        runCurrent()
        val fullState = store.state.value
        assertFalse(fullState.trailerSheet.open)
        assertFalse(fullState.player.trailerMode)
        assertTrue(fullState.player.isPlaying)
        assertEquals(listOf("full1", "full2"), fullState.player.queue.map { it.id })

        // Close sheet stops trailerMode playback
        store.openMobileTrailer(
            path = "albums/99",
            headerTitle = "Трейлер альбома",
            entityTitle = "HYPERPOP ATTACK",
            coverUrl = null,
        )
        runCurrent()
        assertTrue(store.state.value.trailerSheet.open)
        assertTrue(store.state.value.player.trailerMode)
        store.closeTrailerSheet()
        runCurrent()
        assertFalse(store.state.value.trailerSheet.open)
        assertFalse(store.state.value.player.trailerMode)
        assertFalse(store.state.value.player.isPlaying)

        // Unavailable trailer closes sheet and shows toast
        store.openMobileTrailer(
            path = "albums/404",
            headerTitle = "Трейлер альбома",
            entityTitle = "Missing",
            coverUrl = null,
        )
        runCurrent()
        assertFalse(store.state.value.trailerSheet.open)
        assertEquals("Трейлер недоступен", store.state.value.toast)

        api.close()
    }

    @Test
    fun webTargetAndRouterMapNewReleasesInApp() {
        assertEquals("new-releases", LandingParser.webTarget("/new-releases"))
        assertEquals("new-releases", LandingParser.webTarget("/editorial-new-releases"))
        assertEquals("new-releases", LandingParser.webTarget("/landing/new-releases"))
        assertEquals("new-releases", LandingParser.webTarget("https://music.yandex.ru/new-releases"))
        assertEquals("new-releases", LandingParser.webTarget("https://music.yandex.ru/new-releases?from=home"))
        assertEquals(
            AppRoute.CollectionSection(block = "new-releases", title = "Новые релизы"),
            AppRouter.routeForTarget("new-releases", "Новые релизы"),
        )
    }

    @Test
    fun concertsBigExtractsCoverAndArtistAvatarFromFallbackFields() {
        val json = Json.parseToJsonElement(
            """
            {
              "items": [
                {
                  "data": {
                    "concert": {
                      "id": "c1",
                      "concertTitle": "Artist Afisha",
                      "city": "Москва",
                      "images": [{"uri": "avatars.mds.yandex.net/get-afisha-images/1/2/%%"}],
                      "artist": {"cover": {"uri": "avatars.yandex.net/get-music-content/1/2/%%"}}
                    }
                  }
                },
                {
                  "type": "concert_item",
                  "data": {
                    "concert": {
                      "id": "c2",
                      "concertTitle": "Artist Avatar Only",
                      "city": "Казань",
                      "artists": [{"ogImage": "avatars.yandex.net/get-music-content/3/4/{size}"}]
                    }
                  }
                },
                {
                  "type": "concert_item",
                  "data": {
                    "concert": {
                      "id": "c3",
                      "concertTitle": "CoverUri Field",
                      "city": "Сочи",
                      "coverUri": "//avatars.yandex.net/get-music-content/5/6/%%"
                    }
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        val block = LandingParser.parseBlock("CONCERTS_BIG", json)
        assertEquals(3, block.cards.size)
        assertEquals(
            listOf(
                "https://avatars.mds.yandex.net/get-afisha-images/1/2/960x690_noncrop",
                "avatars.yandex.net/get-music-content/1/2/%%",
            ),
            block.cards[0].covers,
        )
        assertEquals(
            listOf("avatars.yandex.net/get-music-content/3/4/%%"),
            block.cards[1].covers,
        )
        assertEquals(
            listOf("https://avatars.yandex.net/get-music-content/5/6/%%"),
            block.cards[2].covers,
        )
    }

    @Test
    fun newReleasesHydratesFromLanding3AndFallsBackToLandingBlock() = runTest {
        val engine = MockEngine.create {
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/landing3/new-releases") -> respond(
                        content = """{"result":{"newReleases":[101,102]}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.endsWith("/albums") -> respond(
                        content = """
                            {
                              "result": [
                                {"id": 101, "title": "Release One", "artists": [{"id": 1, "name": "Artist 1"}]},
                                {"id": 102, "title": "Release Two", "artists": [{"id": 2, "name": "Artist 2"}]}
                              ]
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    else -> respond(
                        content = """{"result":{}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api = api, scope = backgroundScope)

        store.openTarget("new-releases", "Новые релизы")
        val settled = store.state.first { !it.collectionSection.loading && it.collectionSection.tabs.isNotEmpty() }
        assertEquals(AppRoute.CollectionSection("new-releases", "Новые релизы"), settled.route)
        assertEquals("Новые релизы", settled.collectionSection.title)
        assertEquals(listOf("Release One", "Release Two"), settled.collectionSection.tabs.single().second.map { it.title })

        // Verify fallback when /landing3/new-releases fails
        val fallbackEngine = MockEngine.create {
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/landing3/new-releases") -> respond(
                        content = """{"error":{"name":"not-found"}}""",
                        status = HttpStatusCode.NotFound,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.endsWith("/landing/block/new-releases") -> respond(
                        content = """
                            {
                              "newReleases": [
                                {
                                  "album": {"id": 201, "title": "Fallback Release"},
                                  "artists": [{"name": "Fallback Artist"}],
                                  "releaseDate": "2026-12-01T00:00:00+03:00"
                                }
                              ]
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    else -> respond(
                        content = """{"result":{}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
        }
        val fallbackApi = YaMusicApi(HttpClient(fallbackEngine))
        val fallbackCards = fallbackApi.newReleases().getOrThrow()
        assertEquals(1, fallbackCards.size)
        assertEquals("Fallback Release", fallbackCards.single().title)
        assertEquals("Fallback Artist", fallbackCards.single().subtitle)
        assertEquals("album:201", fallbackCards.single().target)

        api.close()
        fallbackApi.close()
    }

    @Test
    fun trimMemoryCachesClearsInactivePagesAndPreservesActivePlayback() = runTest {
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope)
        val activeTrack = Track(id = "t1", title = "Active", artists = "Artist", durationMs = 180_000L)
        store._state.value = store._state.value.copy(
            route = AppRoute.Trends,
            player = PlayerUiState(queue = listOf(activeTrack), index = 0, isPlaying = true),
            landings = mapOf(
                "main" to LandingPageUiState(skeletonId = "main"),
                "concerts" to LandingPageUiState(skeletonId = "concerts"),
            ),
            cachedListPages = mapOf("likes" to ListPageUiState(target = "likes", title = "Likes")),
            cachedArtistPages = mapOf("a1" to ArtistPageUiState(id = "a1")),
            cachedCollectionSections = mapOf("sec" to CollectionSectionUiState(block = "sec")),
            cachedArtistFamiliar = mapOf("a1" to ArtistFamiliarUiState(artistId = "a1")),
        )

        store.trimMemoryCaches()

        val after = store.state.value
        assertEquals(AppRoute.Trends, after.route)
        assertEquals(listOf(activeTrack), after.player.queue)
        assertTrue(after.player.isPlaying)
        assertEquals(setOf("main"), after.landings.keys)
        assertTrue(after.cachedListPages.isEmpty())
        assertTrue(after.cachedArtistPages.isEmpty())
        assertTrue(after.cachedCollectionSections.isEmpty())
        assertTrue(after.cachedArtistFamiliar.isEmpty())
        api.close()
    }

    @Test
    fun setAppIconUpdatesStatePersistsAndHandlesUnknownIds() = runTest {
        var persisted = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = persisted
            override fun save(settings: PersistedSettings) {
                persisted = settings
            }
        }
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)
        assertEquals(AppIconVariant.Default, store.state.value.appIcon)

        store.setAppIcon(AppIconVariant.Teal)
        assertEquals(AppIconVariant.Teal, store.state.value.appIcon)
        assertEquals("teal", persisted.appIcon)

        // Restore from persisted settings
        val restoredStore = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)
        assertEquals(AppIconVariant.Teal, restoredStore.state.value.appIcon)

        // Unknown persisted IDs fall back gracefully to Default
        val unknownDecoded = PersistedSettings.decodeOrDefault("""{"appIcon":"non_existent_color"}""")
        assertEquals(AppIconVariant.Default.id, unknownDecoded.appIcon)
        assertEquals(AppIconVariant.Default, unknownDecoded.parsedAppIcon())

        api.close()
    }
}
