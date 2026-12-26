package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
class WaveWheelRefreshTest {

    private data class RecordedRequest(
        val path: String,
        val body: String,
    )

    private fun mockApi(
        dispatcher: CoroutineDispatcher,
        onRequest: (RecordedRequest) -> Pair<HttpStatusCode, String>,
    ): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { req ->
                val bodyText = (req.body as? TextContent)?.text.orEmpty()
                val (status, body) = onRequest(RecordedRequest(req.url.encodedPath, bodyText))
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    private fun wheelJson(vararg items: Pair<String, List<String>>): String {
        val serialized = items.joinToString(",") { (name, seeds) ->
            val seedsJson = seeds.joinToString(",") { "\"$it\"" }
            """{"description":"desc","data":{"wave":{"name":"$name","seeds":[$seedsJson]},"agent":{"cover":{"uri":"avatars.yandex.net/get-music-misc/1/icon/%%"},"entity":{"type":"wave"}}}}"""
        }
        return """{"items":[$serialized]}"""
    }

    private fun sessionJson(sessionId: String = "sess-1", trackId: String = "101"): String =
        """{"radioSessionId":"$sessionId","batchId":"batch-$sessionId","sequence":[{"liked":false,"track":{"id":"$trackId","title":"Track $trackId","durationMs":180000,"albums":[{"id":"1"}],"artists":[{"id":"1","name":"Artist"}]}},{"liked":false,"track":{"id":"${trackId}2","title":"Track ${trackId}2","durationMs":180000,"albums":[{"id":"1"}],"artists":[{"id":"1","name":"Artist"}]}},{"liked":false,"track":{"id":"${trackId}3","title":"Track ${trackId}3","durationMs":180000,"albums":[{"id":"1"}],"artists":[{"id":"1","name":"Artist"}]}},{"liked":false,"track":{"id":"${trackId}4","title":"Track ${trackId}4","durationMs":180000,"albums":[{"id":"1"}],"artists":[{"id":"1","name":"Artist"}]}}]}"""

    private fun parseWheelSeeds(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        val root = Json.parseToJsonElement(body).jsonObject
        val context = root["context"]?.jsonObject ?: return emptyList()
        val data = context["data"]?.jsonObject ?: return emptyList()
        return data["seeds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    }

    @Test
    fun playWaveRefreshesWheelWithActiveSeedsWithoutLoadingFlicker() = runTest {
        val wheelRequests = mutableListOf<List<String>>()
        var wheelCallCount = 0
        val api = mockApi(StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.path.endsWith("/wheel/new") -> {
                    wheelCallCount++
                    val seeds = parseWheelSeeds(req.body)
                    wheelRequests += seeds
                    if (wheelCallCount == 1) {
                        HttpStatusCode.OK to wheelJson("Моя волна" to listOf(WAVE))
                    } else {
                        HttpStatusCode.OK to wheelJson(
                            "Моя волна" to listOf(WAVE),
                            "Волна артиста" to listOf("artist:777"),
                        )
                    }
                }
                req.path.endsWith("/rotor/wave/settings") -> HttpStatusCode.OK to """{"result":{"settingRestrictions":{}}}"""
                req.path.endsWith("/rotor/session/new") -> HttpStatusCode.OK to sessionJson("sess-artist", "201")
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        try {
            store.loadWave()
            runCurrent()
            assertEquals(listOf("Моя волна"), store.state.value.wave.wheel.map { it.name })
            assertEquals(listOf(emptyList<String>()), wheelRequests)

            store.playWave(seedOverride = listOf("artist:777"), titleOverride = "Волна артиста")
            runCurrent()
            assertTrue(store.state.value.player.isWaveQueue)
            assertFalse(store.state.value.wave.loading)

            val loadingTransitionsAfterPlaySettled = mutableListOf<Boolean>()
            val collector = backgroundScope.launch {
                store.state.collect { loadingTransitionsAfterPlaySettled += it.wave.loading }
            }
            advanceTimeBy(250L)
            runCurrent()
            collector.cancel()

            assertEquals(2, wheelRequests.size)
            assertEquals(listOf("artist:777"), wheelRequests.last())
            assertEquals(listOf("Моя волна", "Волна артиста"), store.state.value.wave.wheel.map { it.name })
            assertEquals(1, store.state.value.wave.selectedWheelIndex)
            assertFalse(loadingTransitionsAfterPlaySettled.any { it })
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun selectWaveSettingOptionRefreshesWheelWithTunedSeeds() = runTest {
        val wheelRequests = mutableListOf<List<String>>()
        val settingsJson = """
            {
              "result": {
                "settingRestrictions": {
                  "diversity": {
                    "name": "Характер",
                    "possibleValues": [
                      {"name": "Любимое", "serializedSeed": "settingDiversity:favorite", "unspecified": false},
                      {"name": "Любой", "serializedSeed": "", "unspecified": true}
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val api = mockApi(StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.path.endsWith("/wheel/new") -> {
                    val seeds = parseWheelSeeds(req.body)
                    wheelRequests += seeds
                    val label = if ("settingDiversity:favorite" in seeds) "Любимое на волне" else "Моя волна"
                    HttpStatusCode.OK to wheelJson(label to listOf(WAVE))
                }
                req.path.endsWith("/rotor/wave/settings") -> HttpStatusCode.OK to settingsJson
                req.path.endsWith("/rotor/wave/last") -> HttpStatusCode.OK to """{"result":{"seeds":[]}}"""
                req.path.endsWith("/rotor/session/new") -> HttpStatusCode.OK to sessionJson("sess-tuned", "301")
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        try {
            store.loadWave()
            runCurrent()
            assertEquals(1, wheelRequests.size)
            assertEquals(1, store.state.value.wave.settingGroups.size)

            store.selectWaveSettingOption(groupIndex = 0, optionIndex = 0)
            runCurrent()
            assertTrue(store.state.value.player.isWaveQueue)

            advanceTimeBy(250L)
            runCurrent()

            assertEquals(2, wheelRequests.size)
            assertEquals(listOf(WAVE, "settingDiversity:favorite"), wheelRequests.last())
            assertEquals(listOf("Любимое на волне"), store.state.value.wave.wheel.map { it.name })
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun switchingPlaylistsRefreshesWheelAndSuppressesSamePlaylistSpam() = runTest {
        var wheelCallCount = 0
        val api = mockApi(StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.path.endsWith("/wheel/new") -> {
                    wheelCallCount++
                    HttpStatusCode.OK to wheelJson("Wheel #$wheelCallCount" to listOf(WAVE))
                }
                req.path.endsWith("/rotor/wave/settings") -> HttpStatusCode.OK to """{"result":{"settingRestrictions":{}}}"""
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val playlistA = listOf(
            Track(id = "a1", title = "A1", artists = "Art", albumId = "1"),
            Track(id = "a2", title = "A2", artists = "Art", albumId = "1"),
        )
        val playlistB = listOf(
            Track(id = "b1", title = "B1", artists = "Art", albumId = "2"),
        )

        try {
            store.loadWave()
            runCurrent()
            assertEquals(1, wheelCallCount)
            assertEquals("Wheel #1", store.state.value.wave.wheel.first().name)

            // Switch to Playlist A on another screen -> refreshes wheel silently.
            store.navigate(AppRoute.Collection)
            store.playQueue(playlistA, startIndex = 0, sourceTitle = "Playlist A", sourceTarget = "playlist:1:10")
            advanceTimeBy(250L)
            runCurrent()
            assertEquals(2, wheelCallCount)
            assertEquals("Wheel #2", store.state.value.wave.wheel.first().name)

            // Switching tracks within the SAME playlist A within cooldown must not spam /wheel/new.
            store.playQueue(playlistA, startIndex = 1, sourceTitle = "Playlist A", sourceTarget = "playlist:1:10")
            advanceTimeBy(250L)
            runCurrent()
            assertEquals(2, wheelCallCount)

            // Switching to Playlist B has a distinct contextKey -> refreshes wheel.
            store.playQueue(playlistB, startIndex = 0, sourceTitle = "Playlist B", sourceTarget = "playlist:1:20")
            advanceTimeBy(250L)
            runCurrent()
            assertEquals(3, wheelCallCount)
            assertEquals("Wheel #3", store.state.value.wave.wheel.first().name)

            // Offline playlist switch marks wheel dirty without hitting network, then refreshes once online.
            store.setOfflineMode(true)
            store.playQueue(playlistA, startIndex = 0, sourceTitle = "Playlist A", sourceTarget = "playlist:1:10")
            advanceTimeBy(250L)
            runCurrent()
            assertEquals(3, wheelCallCount)

            store.setOfflineMode(false)
            runCurrent()
            val countAfterReconnect = wheelCallCount
            assertTrue(countAfterReconnect >= 4)
            assertEquals("Wheel #$countAfterReconnect", store.state.value.wave.wheel.first().name)

            // Returning to Wave when already clean does not trigger duplicate request.
            store.navigate(AppRoute.Wave)
            advanceTimeBy(250L)
            runCurrent()
            assertEquals(countAfterReconnect, wheelCallCount)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun rapidSwitchesCancelStaleWheelRequestsAndKeepExistingWheelOnTransientError() = runTest {
        val wheelRequests = mutableListOf<List<String>>()
        var failWheel = false
        val api = mockApi(StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.path.endsWith("/wheel/new") -> {
                    val seeds = parseWheelSeeds(req.body)
                    wheelRequests += seeds
                    if (failWheel) {
                        HttpStatusCode.InternalServerError to """{"error":"boom"}"""
                    } else {
                        val name = seeds.firstOrNull() ?: "default"
                        HttpStatusCode.OK to wheelJson("Wave $name" to (seeds.ifEmpty { listOf(WAVE) }))
                    }
                }
                req.path.endsWith("/rotor/wave/settings") -> HttpStatusCode.OK to """{"result":{"settingRestrictions":{}}}"""
                req.path.endsWith("/rotor/session/new") -> HttpStatusCode.OK to sessionJson("sess-rapid", "401")
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        try {
            store.loadWave()
            runCurrent()
            assertEquals(1, wheelRequests.size)

            // Rapidly switch between two waves within the 200ms debounce window.
            store.playWave(seedOverride = listOf("mood:happy"))
            runCurrent()
            advanceTimeBy(50L)
            store.playWave(seedOverride = listOf("mood:sad"))
            runCurrent()
            advanceTimeBy(250L)
            runCurrent()

            assertEquals(2, wheelRequests.size)
            assertEquals(listOf("mood:sad"), wheelRequests.last())
            assertEquals(listOf("Wave mood:sad"), store.state.value.wave.wheel.map { it.name })

            // Transient failure during silent refresh keeps existing wheel intact and does not set error.
            failWheel = true
            store.playWave(seedOverride = listOf("mood:calm"))
            runCurrent()
            advanceTimeBy(250L)
            runCurrent()

            assertEquals(3, wheelRequests.size)
            assertEquals(listOf("Wave mood:sad"), store.state.value.wave.wheel.map { it.name })
            assertNull(store.state.value.wave.error)

            // Navigating away and back to Wave retries because wheelDirty remained true after failure.
            failWheel = false
            store.navigate(AppRoute.Collection)
            store.navigate(AppRoute.Wave)
            runCurrent()
            assertEquals(4, wheelRequests.size)
            assertEquals(listOf("Wave mood:calm"), store.state.value.wave.wheel.map { it.name })
        } finally {
            store.release()
            api.close()
        }
    }
}
