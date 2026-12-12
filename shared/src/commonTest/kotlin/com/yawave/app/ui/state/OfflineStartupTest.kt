package com.yawave.app.ui.state

import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthSession
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.TokenStorage
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        val api = YaMusicApi(HttpClient(engine))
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
        val api = YaMusicApi(HttpClient(engine))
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
    fun automaticOfflineFollowsConnectivityWithoutChangingManualPreference() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api = api, scope = backgroundScope, initialNetworkAvailable = false)

        assertTrue(store.state.value.offlineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertTrue(api.offlineMode)

        store.setOfflineMode(true)
        store.setOfflineMode(false)
        assertTrue(store.state.value.offlineMode, "Missing connectivity keeps automatic offline enabled")
        assertFalse(store.state.value.manualOfflineMode)

        store.updateNetworkAvailability(true)
        assertFalse(store.state.value.offlineMode)
        assertFalse(store.state.value.manualOfflineMode)
        assertFalse(api.offlineMode)

        store.setOfflineMode(true)
        store.updateNetworkAvailability(false)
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
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api = api, scope = backgroundScope, initialNetworkAvailable = false)
        val downloaded = ChartTrack(Track(id = "downloaded", title = "Downloaded"), position = 1, progress = "")
        val onlineOnly = ChartTrack(Track(id = "online-only", title = "Online only"), position = 2, progress = "")
        val cachedChart = listOf(downloaded, onlineOnly)
        store._state.value = store._state.value.copy(
            chart = ChartUiState(tracks = cachedChart),
            downloadedTracks = listOf(downloaded.track),
        )

        store.loadChart()
        assertEquals(listOf(downloaded), store.state.value.chart.tracks)

        store.updateNetworkAvailability(true)
        assertEquals(cachedChart, store.state.value.chart.tracks)
        api.close()
    }
}
