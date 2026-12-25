package com.yawave.app.ui.state

import com.yawave.app.network.ApiTarget
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.YnisonApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.isTargetPinned
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class UiAndPlaybackFixesTest {

    private class InMemorySettingsStorage(var current: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        override fun load(): PersistedSettings = current
        override fun save(settings: PersistedSettings) {
            current = settings
        }
    }

    private fun mockApi(
        dispatcher: CoroutineDispatcher? = null,
        onRequest: (String) -> String = { """{"result":{}}""" },
    ): YaMusicApi {
        val engine = MockEngine(MockEngineConfig().apply {
            if (dispatcher != null) this.dispatcher = dispatcher
            addHandler { req ->
                respond(
                    content = onRequest(req.url.encodedPath),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        })
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    @Test
    fun parsePinMarksOnlyDuoWavesAsRoundAndRegularWavesAsNonRound() {
        val regularWaveJson = Json.parseToJsonElement(
            """
            {
              "type": "wave_item",
              "data": {
                "title": "Любимое",
                "header": "Моя волна",
                "stationId": "user:onyourwave",
                "agent": { "cover": { "uri": "avatars.yandex.net/get-music-misc/note/%%" } }
              }
            }
            """.trimIndent(),
        )
        val regularPin = assertNotNull(JsonParsers.parsePin(regularWaveJson))
        assertFalse(regularPin.round, "Regular wave pin must not be circular")
        assertEquals("station:user:onyourwave", regularPin.target)

        val duoWaveJson = Json.parseToJsonElement(
            """
            {
              "type": "wave_item",
              "data": {
                "title": "Волна с другом",
                "header": "Моя волна на двоих",
                "stationId": "multivibe:room-42",
                "agent": { "cover": { "uri": "avatars.yandex.net/get-yapic/123/%%" } }
              }
            }
            """.trimIndent(),
        )
        val duoPin = assertNotNull(JsonParsers.parsePin(duoWaveJson))
        assertTrue(duoPin.round, "Duo wave pin must remain circular")
        assertEquals("station:multivibe:room-42", duoPin.target)

        val artistJson = Json.parseToJsonElement(
            """
            {
              "type": "artist_item",
              "data": { "id": "555", "name": "Artist", "cover": { "uri": "avatars.yandex.net/a/%%" } }
            }
            """.trimIndent(),
        )
        val artistPin = assertNotNull(JsonParsers.parsePin(artistJson))
        assertTrue(artistPin.round, "Artist pin must remain circular")
    }

    @Test
    fun backgroundPlaybackDefaultsOnAndRemembersOptOutAcrossRestarts() = runTest {
        assertTrue(PersistedSettings().runInBackground)
        val legacy = PersistedSettings.decodeOrDefault("""{"autostart":true}""")
        assertTrue(legacy.autostart)
        assertTrue(legacy.runInBackground)
        val storage = InMemorySettingsStorage(legacy)
        val api = mockApi()
        val store = AppStore(api = api, scope = backgroundScope, settingsStorage = storage)
        assertTrue(store.state.value.runInBackground)
        store.setRunInBackground(false)
        assertFalse(store.state.value.runInBackground)
        assertFalse(storage.current.runInBackground)
        store.release()

        val restored = PersistedSettings.decodeOrDefault(PersistedSettings.encode(storage.current))
        val reopened = AppStore(api = api, scope = backgroundScope, settingsStorage = InMemorySettingsStorage(restored))
        assertFalse(reopened.state.value.runInBackground)
        assertTrue(reopened.state.value.autostart)
        reopened.release()
        api.close()
    }

    @Test
    fun lastPlayingTrackIsPersistedAndRestoredOnNextAppOpen() = runTest {
        val storage = InMemorySettingsStorage()
        val api1 = mockApi()
        val store1 = AppStore(api = api1, scope = backgroundScope, settingsStorage = storage)
        val track = Track(
            id = "track-99",
            albumId = "alb-1",
            title = "Last Played Song",
            artists = "Test Artist",
            artistList = listOf(Named(id = "a1", name = "Test Artist")),
            durationMs = 200_000L,
            cover = "avatars.yandex.net/cover/%%",
            explicit = true,
            color = RgbColor(120, 40, 200),
        )

        store1.playQueue(listOf(track), startIndex = 0, sourceTitle = "Мой плейлист")
        store1.seekTo(0.25f) // 50s
        advanceTimeBy(300L)
        runCurrent()
        store1.release()

        // Verify JSON round-trip via PersistedSettings
        val encoded = PersistedSettings.encode(storage.current)
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertNotNull(decoded.lastTrack)
        assertEquals("track-99", decoded.lastTrack.id)
        assertEquals(50f, decoded.lastPositionSec, 0.5f)
        assertEquals("Мой плейлист", decoded.lastSourceTitle)

        // Simulate app reopen with a fresh AppStore
        val api2 = mockApi()
        val store2 = AppStore(
            api = api2,
            scope = backgroundScope,
            settingsStorage = InMemorySettingsStorage(decoded),
        )
        val restoredPlayer = store2.state.value.player
        assertEquals("track-99", restoredPlayer.currentTrack?.id)
        assertEquals("Last Played Song", restoredPlayer.currentTrack?.title)
        assertEquals("Test Artist", restoredPlayer.currentTrack?.artists)
        assertEquals(RgbColor(120, 40, 200), restoredPlayer.currentTrack?.color)
        assertFalse(restoredPlayer.isPlaying, "Restored track should start paused")
        assertEquals(50f, restoredPlayer.positionSec, 0.5f)
        assertEquals("Мой плейлист", restoredPlayer.sourceTitle)

        // Resuming playback should keep restored position
        store2.togglePlayPause()
        assertTrue(store2.state.value.player.isPlaying)
        assertEquals(50f, store2.state.value.player.positionSec, 0.5f)

        api1.close()
        api2.close()
    }

    @Test
    fun persistedTrackHandlesInvalidPositionAndBlankIdSafely() {
        val clamped = PersistedSettings(
            lastTrack = PersistedTrack(id = "t1", title = "Song", durationMs = 60_000L),
            lastPositionSec = Float.NaN,
        ).normalized()
        assertEquals(0f, clamped.lastPositionSec)

        val blankTrack = PersistedTrack(id = "   ", title = "Invalid").toTrack()
        assertNull(blankTrack)
    }

    @Test
    fun bootstrapFallsBackToHistoryWhenNoLocalLastTrackExists() = runTest {
        val api = mockApi(StandardTestDispatcher(testScheduler)) { path ->
            when {
                path.contains("/music-history") -> """
                    {
                      "result": {
                        "historyTabs": [
                          {
                            "date": "2026-12-09",
                            "items": [
                              {
                                "context": {
                                  "type": "playlist",
                                  "data": {
                                    "fullModel": {
                                      "uid": 1,
                                      "kind": 100,
                                      "title": "Вечерний чилл"
                                    }
                                  }
                                },
                                "tracks": [
                                  {
                                    "type": "track",
                                    "data": {
                                      "fullModel": {
                                        "id": "hist-777",
                                        "title": "History Track",
                                        "durationMs": 180000,
                                        "artists": [{ "id": "ar1", "name": "Hist Artist" }]
                                      }
                                    }
                                  }
                                ]
                              }
                            ]
                          }
                        ]
                      }
                    }
                """.trimIndent()
                else -> """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        assertNull(store.state.value.player.currentTrack)

        store.bootstrap()
        runCurrent()

        val p = store.state.value.player
        assertEquals("hist-777", p.currentTrack?.id)
        assertEquals("History Track", p.currentTrack?.title)
        assertFalse(p.isPlaying, "History-restored track must start paused")
        api.close()
    }

    @Test
    fun playlistWaveSeedUsesUnderscoreAndHandlesLikes() {
        assertEquals("playlist:12345_1002", ApiTarget.playlistWaveSeed("playlist:12345:1002"))
        assertEquals("playlist:12345_1002", ApiTarget.playlistWaveSeed("playlist:12345_1002"))
        assertEquals("user:onyourwave", ApiTarget.playlistWaveSeed("likes"))
        assertEquals("user:onyourwave", ApiTarget.playlistWaveSeed("playlist:12345:3"))
    }

    @Test
    fun togglePinNormalizesLikesTargetAndMatchesServerPin() = runTest {
        val pinBodies = mutableListOf<String>()
        val engine = MockEngine { req ->
            if (req.url.encodedPath == "/pin/playlist") pinBodies += (req.body as TextContent).text
            respond(
                content = """{"result":{"pins":[{"type":"playlist_item","data":{"uid":42,"kind":3,"title":"Мне нравится"}}]}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = YaMusicApi(HttpClient(engine))
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "u"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.togglePin("likes")
        runCurrent()
        withContext(Dispatchers.Default) {
            repeat(50) {
                if (store.state.value.pins.isNotEmpty()) return@withContext
                delay(10L)
            }
        }
        runCurrent()

        assertEquals(
            Json.parseToJsonElement("""{"uid":42,"kind":3}"""),
            Json.parseToJsonElement(pinBodies.single()),
        )
        assertTrue(isTargetPinned(store.state.value.pins, "likes"))
        assertTrue(isTargetPinned(store.state.value.pins, "playlist:42:3"))
        api.close()
    }

    @Test
    fun ynisonRestoreRespectsTimestampAndDoesNotClobberNewerLocalTrack() = runTest {
        val ynisonJson = Json.parseToJsonElement(
            """
            {
              "player_state": {
                "player_queue": {
                  "entity_type": "PLAYLIST",
                  "entity_id": "1:2",
                  "current_playable_index": 0,
                  "playable_list": [{ "playable_type": "TRACK", "playable_id": "ynison-1" }],
                  "version": { "timestamp_ms": 1000 }
                },
                "status": {
                  "progress_ms": 42000,
                  "version": { "timestamp_ms": 1500 }
                }
              }
            }
            """.trimIndent(),
        )
        val parsed = assertNotNull(YnisonApi.parseState(ynisonJson))
        assertEquals(1500L, parsed.timestampMs)
        assertEquals(42_000L, parsed.progressMs)

        val tracksResponse = """
            {
              "result": [
                {
                  "id": "ynison-1",
                  "title": "Phone Track",
                  "durationMs": 200000,
                  "artists": [{ "id": "a9", "name": "Phone Artist" }]
                }
              ]
            }
        """.trimIndent()

        // Case 1: Local track is NEWER (lastPlayedAtMs = 5000 > ynison 1500) -> keep local track!
        val localSettings = PersistedSettings(
            lastTrack = PersistedTrack(id = "local-1", title = "Local Track", durationMs = 180_000L),
            lastPositionSec = 30f,
            lastPlayedAtMs = 5000L,
            lastSourceTitle = "Локальный плейлист",
        )
        val api1 = mockApi(StandardTestDispatcher(testScheduler)) { path -> if (path.contains("/tracks")) tracksResponse else """{"result":{}}""" }
        val store1 = AppStore(
            api = api1,
            scope = backgroundScope,
            settingsStorage = InMemorySettingsStorage(localSettings),
            ynisonFetcher = { parsed },
        )
        store1.bootstrap()
        runCurrent()
        assertEquals("local-1", store1.state.value.player.currentTrack?.id)
        assertEquals("Локальный плейлист", store1.state.value.player.sourceTitle)
        assertEquals(30f, store1.state.value.player.positionSec, 0.5f)
        api1.close()

        // Case 2: Ynison track is NEWER (timestampMs = 9000 > local 5000) -> adopt Ynison track & clear stale sourceTitle!
        val newerYnison = parsed.copy(timestampMs = 9000L)
        val api2 = mockApi(StandardTestDispatcher(testScheduler)) { path -> if (path.contains("/tracks")) tracksResponse else """{"result":{}}""" }
        val store2 = AppStore(
            api = api2,
            scope = backgroundScope,
            settingsStorage = InMemorySettingsStorage(localSettings),
            ynisonFetcher = { newerYnison },
        )
        store2.bootstrap()
        runCurrent()
        assertEquals("ynison-1", store2.state.value.player.currentTrack?.id)
        assertEquals("Phone Track", store2.state.value.player.currentTrack?.title)
        assertEquals(42f, store2.state.value.player.positionSec, 0.5f)
        assertEquals("", store2.state.value.player.sourceTitle)
        api2.close()
    }

    @Test
    fun parsePinDetectsDuoWaveInTitleToo() {
        val duoTitleJson = Json.parseToJsonElement(
            """
            {
              "type": "wave_item",
              "data": {
                "title": "Моя волна на двоих",
                "header": "Волна",
                "stationId": "user:custom-duo",
                "agent": { "cover": { "uri": "avatars.yandex.net/get-yapic/1/%%" } }
              }
            }
            """.trimIndent(),
        )
        val pin = assertNotNull(JsonParsers.parsePin(duoTitleJson))
        assertTrue(pin.round)
    }
}
