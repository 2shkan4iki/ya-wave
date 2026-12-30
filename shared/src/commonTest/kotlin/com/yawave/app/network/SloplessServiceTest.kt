package com.yawave.app.network

import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.extractSloplessArtistId
import com.yawave.app.ui.components.isArtistIdHiddenBySlopless
import com.yawave.app.ui.components.isCardHiddenBySlopless
import com.yawave.app.ui.components.isTrackHiddenBySlopless
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.SloplessMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SloplessServiceTest {

    @BeforeTest
    fun setUp() {
        HttpClientFactory.offlineMode = false
        SloplessService.clearCache()
    }

    @AfterTest
    fun tearDown() {
        HttpClientFactory.offlineMode = false
        SloplessService.clearCache()
    }

    private fun track(id: String, artistId: String): Track = Track(
        id = id,
        title = "Track $id",
        artists = "Artist $artistId",
        artistList = listOf(Named(id = artistId, name = "Artist $artistId")),
    )

    @Test
    fun batchCheckDeduplicatesSharedArtistAndSkipsTrackRequests() = runTest {
        val artistRequests = mutableListOf<String>()
        val trackRequests = mutableListOf<String>()

        val client = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/artist/ai-artist") -> {
                        artistRequests += path
                        respond(
                            content = """{"aiTracks":5,"totalTracks":10,"aiRatio":0.5,"clean":false}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                    path.endsWith("/artist/clean-artist") -> {
                        artistRequests += path
                        respond(
                            content = """{"aiTracks":0,"totalTracks":20,"aiRatio":0.0,"clean":true}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                    path.contains("/track/") -> {
                        trackRequests += path
                        respond(
                            content = """{"score":0.0}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                    else -> respond("{}", HttpStatusCode.NotFound)
                }
            },
        )

        val aiTracks = (1..8).map { track("ai-$it", "ai-artist") }
        val cleanTracks = (1..8).map { track("clean-$it", "clean-artist") }
        val detected = LinkedHashSet<String>()

        SloplessService.checkTracks(
            tracks = aiTracks + cleanTracks,
            mode = SloplessMode.Balanced,
            thresholdPercent = 10,
            client = client,
            maxConcurrency = 4,
            onAiTracksDetected = { detected += it },
        )

        assertEquals(2, artistRequests.size, "Should fire exactly 1 request per distinct artist")
        assertTrue(trackRequests.isEmpty(), "Should skip /track/{id} for AI and definitivelyClean artists")
        assertEquals((1..8).map { "ai-$it" }.toSet(), detected)
    }

    @Test
    fun concurrentInFlightChecksCoalesceSingleArtistRequest() = runTest {
        var artistHits = 0
        val client = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                if (path.endsWith("/artist/shared-1")) {
                    artistHits++
                    delay(25)
                    respond(
                        content = """{"aiRatio":0.8,"clean":false}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                } else {
                    respond("{}", HttpStatusCode.NotFound)
                }
            },
        )

        val results = (1..6).map { idx ->
            async {
                SloplessService.checkTrack(
                    trackId = "t-$idx",
                    artistIds = listOf("shared-1"),
                    mode = SloplessMode.Balanced,
                    thresholdPercent = 10,
                    client = client,
                )
            }
        }.awaitAll()

        assertEquals(1, artistHits, "Concurrent requests for the same artist must coalesce into 1 HTTP call")
        assertTrue(results.all { it })
    }

    @Test
    fun modesAndEvaluateCachedAiTrackIdsRecomputeOnThresholdChange() = runTest {
        val client = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/artist/mid-artist") -> respond(
                        content = """{"aiRatio":0.15,"clean":false}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    path.endsWith("/track/t-human") -> respond(
                        content = """{"score":0.10}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    path.endsWith("/track/t-ai") -> respond(
                        content = """{"score":0.85}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    else -> respond("{}", HttpStatusCode.NotFound)
                }
            },
        )

        val tHuman = track("t-human", "mid-artist")
        val tAi = track("t-ai", "mid-artist")
        val allTracks = listOf(tHuman, tAi)

        // Populate both artist and track caches via Balanced(25%) where artist ratio 15% < 25%
        val detectedBalanced25 = LinkedHashSet<String>()
        SloplessService.checkTracks(
            tracks = allTracks,
            mode = SloplessMode.Balanced,
            thresholdPercent = 25,
            client = client,
            onAiTracksDetected = { detectedBalanced25 += it },
        )
        assertEquals(setOf("t-ai"), detectedBalanced25)

        // Balanced(10%): artist ratio 15% >= 10% flags both tracks from cache
        assertEquals(
            setOf("t-human", "t-ai"),
            SloplessService.evaluateCachedAiTrackIds(allTracks, SloplessMode.Balanced, 10),
        )
        // Balanced(25%): artist ratio 15% < 25%, only t-ai has score > 0.5
        assertEquals(
            setOf("t-ai"),
            SloplessService.evaluateCachedAiTrackIds(allTracks, SloplessMode.Balanced, 25),
        )
        // Paranoid: any aiRatio > 0 flags both
        assertEquals(
            setOf("t-human", "t-ai"),
            SloplessService.evaluateCachedAiTrackIds(allTracks, SloplessMode.Paranoid, 50),
        )
        // TrackOnly: ignores artist ratio, only t-ai
        assertEquals(
            setOf("t-ai"),
            SloplessService.evaluateCachedAiTrackIds(allTracks, SloplessMode.TrackOnly, 5),
        )
    }

    @Test
    fun appStoreProactiveListDetectionBadgesWithoutAutoSkipAndRecomputesOnSettingsChange() = runTest {
        val testDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val sloplessClient = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = testDispatcher
                    addHandler { req ->
                        val path = req.url.encodedPath
                        when {
                            path.endsWith("/artist/a-mid") -> respond(
                                content = """{"aiRatio":0.15,"clean":false}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            path.endsWith("/artist/a-clean") -> respond(
                                content = """{"aiRatio":0.0,"clean":true}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            path.endsWith("/track/mid-1") -> respond(
                                content = """{"score":0.10}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            path.endsWith("/track/mid-2") -> respond(
                                content = """{"score":0.92}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            else -> respond("{}", HttpStatusCode.NotFound)
                        }
                    }
                },
            ),
        )
        val dummyApiClient = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = testDispatcher
                    addHandler { respond("{}", HttpStatusCode.NotFound) }
                },
            ),
        )
        val store = AppStore(
            api = YaMusicApi(client = dummyApiClient),
            scope = backgroundScope,
            sloplessClient = sloplessClient,
        )

        store.setSloplessEnabled(true)
        store.setSloplessBlockEnabled(true)
        store.setSloplessMode(SloplessMode.Balanced)
        store.setSloplessArtistThreshold(10)

        val tracks = listOf(
            track("mid-1", "a-mid"),
            track("mid-2", "a-mid"),
            track("clean-1", "a-clean"),
        )
        store.observeTracksForSlopless(tracks)
        advanceTimeBy(300)
        advanceUntilIdle()

        // Both a-mid tracks should be badged while nothing is playing, and no auto-skip/toast occurs
        assertNull(store.state.value.player.currentTrack)
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(setOf("mid-1", "mid-2"), store.state.value.sloplessAiTrackIds)
        assertNull(store.state.value.toast)

        // Raising threshold to 25% should immediately clear stale mid-1 and verify tracks: only mid-2 remains AI
        store.setSloplessArtistThreshold(25)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("mid-2"), store.state.value.sloplessAiTrackIds)

        // Switching to Paranoid should flag both a-mid tracks again from cache
        store.setSloplessMode(SloplessMode.Paranoid)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("mid-1", "mid-2"), store.state.value.sloplessAiTrackIds)

        // Switching to TrackOnly should only flag mid-2
        store.setSloplessMode(SloplessMode.TrackOnly)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("mid-2"), store.state.value.sloplessAiTrackIds)

        store.release()
    }

    @Test
    fun switchingFromTrackOnlyToBalancedStillFetchesUncachedArtistAndFlagsAi() = runTest {
        val artistRequests = mutableListOf<String>()
        val trackRequests = mutableListOf<String>()
        val client = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/track/t-clean-score") -> {
                        trackRequests += path
                        respond(
                            content = """{"score":0.05}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                    path.endsWith("/artist/ai-artist-uncached") -> {
                        artistRequests += path
                        respond(
                            content = """{"aiTracks":6,"totalTracks":10,"aiRatio":0.6,"clean":false}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                    else -> respond("{}", HttpStatusCode.NotFound)
                }
            },
        )

        val item = track("t-clean-score", "ai-artist-uncached")

        // 1. Check in TrackOnly mode: fetches only /track/{id}, caches clean score, does not fetch artist
        val trackOnlyDetected = LinkedHashSet<String>()
        SloplessService.checkTracks(
            tracks = listOf(item),
            mode = SloplessMode.TrackOnly,
            thresholdPercent = 10,
            client = client,
            onAiTracksDetected = { trackOnlyDetected += it },
        )
        assertTrue(trackOnlyDetected.isEmpty())
        assertEquals(listOf("/api/track/t-clean-score"), trackRequests)
        assertTrue(artistRequests.isEmpty())

        // In Balanced mode, clean track verdict alone must stay indeterminate while artist is uncached
        assertNull(
            SloplessService.cachedIsAi(
                trackId = item.id,
                artistIds = listOf("ai-artist-uncached"),
                mode = SloplessMode.Balanced,
                thresholdPercent = 10,
            ),
        )

        // 2. Switch to Balanced mode: must still fetch /artist/{id} and flag the track as AI
        val balancedDetected = LinkedHashSet<String>()
        SloplessService.checkTracks(
            tracks = listOf(item),
            mode = SloplessMode.Balanced,
            thresholdPercent = 10,
            client = client,
            onAiTracksDetected = { balancedDetected += it },
        )
        assertEquals(listOf("/api/artist/ai-artist-uncached"), artistRequests)
        assertEquals(listOf("/api/track/t-clean-score"), trackRequests, "Track verdict should remain cached")
        assertEquals(setOf("t-clean-score"), balancedDetected)
    }

    @Test
    fun checkArtistsAndEvaluateCachedAiArtistIdsAcrossModes() = runTest {
        val artistRequests = mutableListOf<String>()
        val client = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                artistRequests += path
                when {
                    path.endsWith("/artist/a-mid") -> respond(
                        content = """{"aiRatio":0.15,"clean":false}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    path.endsWith("/artist/a-clean") -> respond(
                        content = """{"aiRatio":0.0,"clean":true}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    path.endsWith("/artist/a-high") -> respond(
                        content = """{"aiRatio":0.6,"clean":false}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                    else -> respond("{}", HttpStatusCode.NotFound)
                }
            },
        )

        val ids = listOf("a-mid", "a-clean", "a-high", "a-mid", " ")

        // TrackOnly never fetches or flags artists
        val trackOnlyDetected = SloplessService.checkArtists(
            artistIds = ids,
            mode = SloplessMode.TrackOnly,
            thresholdPercent = 10,
            client = client,
        )
        assertTrue(trackOnlyDetected.isEmpty())
        assertTrue(artistRequests.isEmpty())

        // Balanced(25%): fetches each distinct artist once, only a-high (60% >= 25%) is flagged
        val callbackHits = LinkedHashSet<String>()
        val balanced25 = SloplessService.checkArtists(
            artistIds = ids,
            mode = SloplessMode.Balanced,
            thresholdPercent = 25,
            client = client,
            onAiArtistsDetected = { callbackHits += it },
        )
        assertEquals(3, artistRequests.size)
        assertEquals(setOf("a-high"), balanced25)
        assertEquals(setOf("a-high"), callbackHits)

        // Cached evaluation across thresholds and modes without additional HTTP requests
        assertEquals(
            setOf("a-mid", "a-high"),
            SloplessService.evaluateCachedAiArtistIds(ids, SloplessMode.Balanced, 10),
        )
        assertEquals(
            setOf("a-high"),
            SloplessService.evaluateCachedAiArtistIds(ids, SloplessMode.Balanced, 25),
        )
        assertEquals(
            setOf("a-mid", "a-high"),
            SloplessService.evaluateCachedAiArtistIds(ids, SloplessMode.Paranoid, 50),
        )
        assertTrue(
            SloplessService.evaluateCachedAiArtistIds(ids, SloplessMode.TrackOnly, 5).isEmpty(),
        )

        // Second checkArtists call uses cache and emits cached hits immediately without network calls
        val cachedCallbackHits = LinkedHashSet<String>()
        val balanced10 = SloplessService.checkArtists(
            artistIds = ids,
            mode = SloplessMode.Balanced,
            thresholdPercent = 10,
            client = client,
            onAiArtistsDetected = { cachedCallbackHits += it },
        )
        assertEquals(3, artistRequests.size)
        assertEquals(setOf("a-mid", "a-high"), balanced10)
        assertEquals(setOf("a-mid", "a-high"), cachedCallbackHits)
    }

    @Test
    fun appStoreHideFromListsGatingResetAndPersistence() = runTest {
        val testDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val dummyApiClient = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = testDispatcher
                    addHandler { respond("{}", HttpStatusCode.NotFound) }
                },
            ),
        )
        var savedSettings = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = savedSettings
            override fun save(settings: PersistedSettings) {
                savedSettings = settings
            }
        }

        val store = AppStore(
            api = YaMusicApi(client = dummyApiClient),
            scope = backgroundScope,
            settingsStorage = storage,
        )

        // Gated while sloplessEnabled == false
        store.setSloplessHideFromLists(true)
        assertFalse(store.state.value.sloplessHideFromLists)
        assertFalse(savedSettings.sloplessHideFromLists)

        // Enabling Slopless allows enabling hide-from-lists and persists it
        store.setSloplessEnabled(true)
        store.setSloplessHideFromLists(true)
        assertTrue(store.state.value.sloplessHideFromLists)
        assertTrue(savedSettings.sloplessHideFromLists)

        // JSON roundtrip preserves sloplessHideFromLists
        val encoded = PersistedSettings.encode(savedSettings)
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertTrue(decoded.sloplessHideFromLists)

        // Restoring into a fresh AppStore preserves sloplessHideFromLists
        val restoredStore = AppStore(
            api = YaMusicApi(client = dummyApiClient),
            scope = backgroundScope,
            settingsStorage = storage,
        )
        assertTrue(restoredStore.state.value.sloplessEnabled)
        assertTrue(restoredStore.state.value.sloplessHideFromLists)

        // Disabling Slopless resets sloplessHideFromLists to false and persists it
        restoredStore.setSloplessEnabled(false)
        assertFalse(restoredStore.state.value.sloplessHideFromLists)
        assertFalse(savedSettings.sloplessHideFromLists)

        store.release()
        restoredStore.release()
    }

    @Test
    fun appStoreObserveArtistIdPopulatesAndRecomputesOnSettingsChange() = runTest {
        val testDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val sloplessClient = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = testDispatcher
                    addHandler { req ->
                        val path = req.url.encodedPath
                        when {
                            path.endsWith("/artist/123") -> respond(
                                content = """{"aiRatio":0.15,"clean":false}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            path.endsWith("/artist/456") -> respond(
                                content = """{"aiRatio":0.0,"clean":true}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                            else -> respond("{}", HttpStatusCode.NotFound)
                        }
                    }
                },
            ),
        )
        val dummyApiClient = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = testDispatcher
                    addHandler { respond("{}", HttpStatusCode.NotFound) }
                },
            ),
        )
        val store = AppStore(
            api = YaMusicApi(client = dummyApiClient),
            scope = backgroundScope,
            sloplessClient = sloplessClient,
        )

        store.setSloplessEnabled(true)
        store.setSloplessMode(SloplessMode.Balanced)
        store.setSloplessArtistThreshold(10)

        // Supports raw IDs and "artist:<id>/..." navigation targets
        store.observeArtistIdForSlopless("artist:123/tracks")
        store.observeArtistIdForSlopless("456")
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("123"), store.state.value.sloplessAiArtistIds)

        // Raising threshold to 25% clears 123 (15% < 25%)
        store.setSloplessArtistThreshold(25)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertTrue(store.state.value.sloplessAiArtistIds.isEmpty())

        // Paranoid flags 123 again from cache
        store.setSloplessMode(SloplessMode.Paranoid)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("123"), store.state.value.sloplessAiArtistIds)

        // TrackOnly clears artist AI set
        store.setSloplessMode(SloplessMode.TrackOnly)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertTrue(store.state.value.sloplessAiArtistIds.isEmpty())

        // Re-enabling Balanced(10%) restores 123, and disabling Slopless clears it
        store.setSloplessMode(SloplessMode.Balanced)
        store.setSloplessArtistThreshold(10)
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(setOf("123"), store.state.value.sloplessAiArtistIds)

        store.setSloplessEnabled(false)
        assertTrue(store.state.value.sloplessAiArtistIds.isEmpty())

        store.release()
    }

    @Test
    fun sloplessListFilterHelpersEvaluateTracksArtistsAndCards() {
        assertEquals("42", extractSloplessArtistId("artist:42"))
        assertEquals("42", extractSloplessArtistId("artist:42/albums?sort=year"))
        assertNull(extractSloplessArtistId("album:42"))
        assertNull(extractSloplessArtistId("artist:"))

        val aiTrack = track("t-ai", "a-clean")
        val aiArtistTrack = track("t-clean", "a-ai")
        val cleanTrack = track("t-clean", "a-clean")
        val aiTracks = setOf("t-ai")
        val aiArtists = setOf("a-ai")

        assertFalse(isTrackHiddenBySlopless(aiTrack, hideFromLists = false, aiTrackIds = aiTracks, aiArtistIds = aiArtists))
        assertTrue(isTrackHiddenBySlopless(aiTrack, hideFromLists = true, aiTrackIds = aiTracks, aiArtistIds = aiArtists))
        assertTrue(isTrackHiddenBySlopless(aiArtistTrack, hideFromLists = true, aiTrackIds = aiTracks, aiArtistIds = aiArtists))
        assertFalse(isTrackHiddenBySlopless(cleanTrack, hideFromLists = true, aiTrackIds = aiTracks, aiArtistIds = aiArtists))

        assertFalse(isArtistIdHiddenBySlopless("a-ai", hideFromLists = false, aiArtistIds = aiArtists))
        assertTrue(isArtistIdHiddenBySlopless("a-ai", hideFromLists = true, aiArtistIds = aiArtists))
        assertFalse(isArtistIdHiddenBySlopless("a-clean", hideFromLists = true, aiArtistIds = aiArtists))
        assertFalse(isArtistIdHiddenBySlopless(" ", hideFromLists = true, aiArtistIds = aiArtists))

        val aiArtistCard = Card(title = "AI Artist", target = "artist:a-ai")
        val cleanArtistCard = Card(title = "Clean Artist", target = "artist:a-clean")
        val albumCard = Card(title = "Album", target = "album:123")

        assertFalse(isCardHiddenBySlopless(aiArtistCard, hideFromLists = false, aiArtistIds = aiArtists))
        assertTrue(isCardHiddenBySlopless(aiArtistCard, hideFromLists = true, aiArtistIds = aiArtists))
        assertFalse(isCardHiddenBySlopless(cleanArtistCard, hideFromLists = true, aiArtistIds = aiArtists))
        assertFalse(isCardHiddenBySlopless(albumCard, hideFromLists = true, aiArtistIds = aiArtists))
    }
}
