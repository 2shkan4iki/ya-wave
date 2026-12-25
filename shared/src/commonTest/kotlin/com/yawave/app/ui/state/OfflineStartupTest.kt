package com.yawave.app.ui.state

import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthSession
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.TokenStorage
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineStartupTest {
    private class MemoryTokens(var session: AuthSession? = AuthSession(accessToken = "saved-token")) : TokenStorage {
        override fun getOrCreateDeviceId(): String = "test-device"
        override fun loadSession(): AuthSession? = session
        override fun saveSession(session: AuthSession) { this.session = session }
        override fun clearSession() { session = null }
    }

    @Test
    fun savedSessionOpensWhileAccountRequestIsStillPending() = runTest {
        val pendingResponse = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                pendingResponse.await()
                respond("""{"result":{"account":{"uid":42}}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val tokens = MemoryTokens()
        val controller = AuthController(api, tokens, "test", backgroundScope)
        runCurrent()

        assertIs<AuthUiState.Authenticated>(controller.state.value)
        assertEquals("saved-token", api.token)
        assertNotNull(tokens.session)
        pendingResponse.complete(Unit)
        runCurrent()
        api.close()
    }

    @Test
    fun temporaryAccountServerFailureKeepsSavedSession() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { respond("unavailable", HttpStatusCode.ServiceUnavailable) }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val tokens = MemoryTokens()
        val controller = AuthController(api, tokens, "test", backgroundScope)
        advanceTimeBy(2_000L)
        runCurrent()

        assertIs<AuthUiState.Authenticated>(controller.state.value)
        assertNotNull(tokens.session)
        assertEquals("saved-token", api.token)
        api.close()
    }

    @Test
    fun unlockedNetworkLossSuggestsOfflineModeInsteadOfAutoEnablingIt() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(api = api, scope = backgroundScope, initialNetworkAvailable = false)

        // Startup without network does not auto-enable offline mode; it prompts instead.
        assertFalse(store.state.value.offlineMode)
        assertFalse(store.state.value.autoOfflineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertFalse(api.offlineMode)
        assertTrue(store.state.value.showOfflineModePrompt)

        // Accepting suggestion turns on temporary auto-offline without changing manualOfflineMode.
        store.acceptOfflineModeSuggestion()
        assertTrue(store.state.value.offlineMode)
        assertTrue(store.state.value.autoOfflineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertTrue(api.offlineMode)
        assertFalse(store.state.value.showOfflineModePrompt)

        // Reconnecting exits auto-offline and restores online mode.
        store.updateNetworkAvailability(true)
        assertFalse(store.state.value.offlineMode)
        assertFalse(store.state.value.autoOfflineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertFalse(api.offlineMode)
        assertFalse(store.state.value.showOfflineModePrompt)

        // Losing network while unlocked & not playing shows prompt; dismissing hides it.
        store.updateNetworkAvailability(false)
        assertFalse(store.state.value.offlineMode)
        assertTrue(store.state.value.showOfflineModePrompt)
        store.dismissOfflineModeSuggestion()
        assertFalse(store.state.value.showOfflineModePrompt)

        // Reconnecting and losing network again shows prompt again.
        store.updateNetworkAvailability(true)
        store.updateNetworkAvailability(false)
        assertTrue(store.state.value.showOfflineModePrompt)

        // Manual offline stays enabled after reconnecting.
        store.setOfflineMode(true)
        assertTrue(store.state.value.manualOfflineMode)
        assertFalse(store.state.value.autoOfflineMode)
        assertTrue(store.state.value.offlineMode)
        store.updateNetworkAvailability(true)
        assertTrue(store.state.value.offlineMode, "Manual offline stays enabled after reconnecting")
        assertTrue(store.state.value.manualOfflineMode)
        assertTrue(api.offlineMode)

        api.offlineMode = false
        api.close()
    }

    @Test
    fun chartCacheRestoresAfterOfflineFilteringWhenConnectivityReturns() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(api = api, scope = backgroundScope, initialNetworkAvailable = false)
        val downloaded = ChartTrack(Track(id = "downloaded", title = "Downloaded"), position = 1, progress = "")
        val onlineOnly = ChartTrack(Track(id = "online-only", title = "Online only"), position = 2, progress = "")
        val cachedChart = listOf(downloaded, onlineOnly)
        store._state.value = store._state.value.copy(
            chart = ChartUiState(tracks = cachedChart),
            downloadedTracks = listOf(downloaded.track),
        )

        store.acceptOfflineModeSuggestion()
        store.loadChart()
        assertEquals(listOf(downloaded), store.state.value.chart.tracks)

        store.updateNetworkAvailability(true)
        assertEquals(cachedChart, store.state.value.chart.tracks)
        api.close()
    }

    @Test
    fun lockedScreenPlaybackAutomaticallyEntersOfflineAndReturnsOnReconnect() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(api = api, scope = backgroundScope, initialNetworkAvailable = true)
        val track = Track(id = "t1", title = "Playing Track")
        store._state.value = store._state.value.copy(
            player = PlayerUiState(queue = listOf(track), index = 0, isPlaying = true),
        )

        store.updateScreenLocked(true)
        assertFalse(store.state.value.offlineMode)

        store.updateNetworkAvailability(false)
        assertTrue(store.state.value.autoOfflineMode)
        assertTrue(store.state.value.offlineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertTrue(api.offlineMode)
        assertFalse(store.state.value.showOfflineModePrompt)

        store.updateNetworkAvailability(true)
        assertFalse(store.state.value.autoOfflineMode)
        assertFalse(store.state.value.offlineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertFalse(api.offlineMode)

        api.offlineMode = false
        api.close()
    }

    @Test
    fun tunedWaveSwitchesToOfflineOnLockedDisconnectAndRestoresTunedWaveOnReconnect() = runTest {
        val sessionRequests = mutableListOf<String>()
        fun batchJson(sessionId: String, trackId: String, title: String) = """
            {
              "result": {
                "radioSessionId": "$sessionId",
                "batchId": "batch-$sessionId",
                "sequence": [
                  {
                    "track": {
                      "id": "$trackId",
                      "title": "$title",
                      "artists": [{"id": "a1", "name": "Artist"}]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        fun requestBodyText(req: HttpRequestData): String =
            (req.body as? TextContent)?.text.orEmpty()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/rotor/session/new") -> {
                        val body = requestBodyText(req)
                        sessionRequests += body
                        val json = if (sessionRequests.size == 1) {
                            batchJson("online-1", "online-track-1", "Online Track 1")
                        } else {
                            batchJson("online-2", "online-track-2", "Online Track 2")
                        }
                        respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val offlineTrack = Track(id = "offline-1", title = "Offline Track")
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = account,
            initialNetworkAvailable = true,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineWaveCandidates = { listOf(offlineTrack) },
        )

        // Start a tuned wave (with settingDiversity:favorite).
        store.toggleWaveSetting("settingDiversity:favorite")
        store.playWave(
            seedOverride = listOf("user:onyourwave"),
            titleOverride = "Бодрое",
            headerOverride = "Моя волна",
        )
        val onlinePlaying = store.state.first {
            it.player.isWaveQueue &&
                it.wave.playbackMode == WavePlaybackMode.Online &&
                it.player.currentTrack?.id == "online-track-1"
        }
        assertEquals("user:onyourwave", onlinePlaying.wave.activeStation)
        assertEquals(setOf("settingDiversity:favorite"), onlinePlaying.wave.selectedSettings)
        assertTrue(sessionRequests.first().contains("settingDiversity:favorite"))

        // Lock screen and drop connectivity -> auto-offline switches wave to offline version.
        store.updateScreenLocked(true)
        store.updateNetworkAvailability(false)
        val offlineWave = store.state.first {
            it.autoOfflineMode &&
                it.offlineMode &&
                it.wave.playbackMode == WavePlaybackMode.Offline &&
                it.player.queue.any { q -> q.id == "offline-1" }
        }
        assertTrue(offlineWave.autoOfflineMode)
        assertTrue(api.offlineMode)

        // Restore connectivity -> exits auto-offline and restores tuned online wave & settings.
        store.updateNetworkAvailability(true)
        val restored = store.state.first {
            !it.offlineMode &&
                !it.autoOfflineMode &&
                it.wave.playbackMode == WavePlaybackMode.Online &&
                it.wave.sessionId == "online-2"
        }
        assertEquals("user:onyourwave", restored.wave.activeStation)
        assertEquals(setOf("settingDiversity:favorite"), restored.wave.selectedSettings)
        assertEquals("Бодрое", restored.player.sourceTitle)
        assertEquals("Моя волна", restored.player.sourceHeader)
        assertEquals("station:user:onyourwave", restored.player.sourceTarget)
        assertTrue(restored.player.queue.any { it.id == "online-track-2" })
        assertTrue(sessionRequests.size >= 2)
        assertTrue(sessionRequests.last().contains("settingDiversity:favorite"))

        api.offlineMode = false
        api.close()
    }

    @Test
    fun acceptingOfflinePromptWhileWavePausedDoesNotStartPlayback() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val onlineTrack = Track(id = "online-1", title = "Online Track")
        val offlineTrack = Track(id = "offline-1", title = "Offline Track")
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user")),
            initialNetworkAvailable = false,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineWaveCandidates = { listOf(offlineTrack) },
        )
        store._state.value = store._state.value.copy(
            player = PlayerUiState(
                queue = listOf(onlineTrack),
                index = 0,
                isPlaying = false,
                isWaveQueue = true,
            ),
            wave = WaveUiState(
                activeStation = "user:onyourwave",
                playbackMode = WavePlaybackMode.Online,
                tracks = listOf(onlineTrack),
            ),
        )

        store.acceptOfflineModeSuggestion()
        val offlineState = store.state.first {
            it.offlineMode &&
                it.wave.playbackMode == WavePlaybackMode.Offline &&
                it.player.queue.any { q -> q.id == "offline-1" }
        }
        assertTrue(offlineState.autoOfflineMode)
        assertFalse(offlineState.player.isPlaying)

        // Also ensure paused wave with no currentTrack does not start playback.
        val storeIdle = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user")),
            initialNetworkAvailable = false,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineWaveCandidates = { listOf(offlineTrack) },
        )
        storeIdle._state.value = storeIdle._state.value.copy(
            player = PlayerUiState(
                queue = emptyList(),
                index = 0,
                isPlaying = false,
                isWaveQueue = true,
            ),
            wave = WaveUiState(
                activeStation = "user:onyourwave",
                playbackMode = WavePlaybackMode.Online,
            ),
        )
        storeIdle.acceptOfflineModeSuggestion()
        runCurrent()
        assertTrue(storeIdle.state.value.offlineMode)
        assertFalse(storeIdle.state.value.player.isPlaying)

        api.offlineMode = false
        api.close()
    }
}
