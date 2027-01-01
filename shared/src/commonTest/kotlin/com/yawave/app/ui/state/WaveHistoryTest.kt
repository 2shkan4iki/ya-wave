package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class WaveHistoryTest {
    private fun waveApi(dispatcher: CoroutineDispatcher, beforeBatch: suspend () -> Unit = {}): YaMusicApi {
        var batch = 0
        return YaMusicApi(HttpClient(MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                val body = if (request.url.encodedPath.endsWith("/rotor/session/history-session/tracks")) {
                    beforeBatch()
                    batch++
                    val sequence = (0..3).joinToString {
                        """{"track":{"id":"new-$batch-$it","title":"Next track","durationMs":180000}}"""
                    }
                    """{"batchId":"b$batch","sequence":[$sequence]}"""
                } else {
                    """{"result":{}}"""
                }
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    private fun AppStore.seedWave(queue: List<Track>, index: Int, order: List<Int> = emptyList()) {
        activeWaveStation = "user:onyourwave"
        activeWaveSessionId = "history-session"
        shuffleOrder = order
        _state.value = _state.value.copy(
            wave = WaveUiState(tracks = queue, sessionId = activeWaveSessionId, activeStation = activeWaveStation),
            player = PlayerUiState(queue = queue, index = index, isWaveQueue = true, isPlaying = true, shuffle = order.isNotEmpty()),
        )
    }

    private fun historyTracks(): List<Track> = List(100) { Track(id = "old-$it", title = "Track $it", durationMs = 180_000L) }

    @Test
    fun repeatedRefillsKeepOnly64PastTracksAndRetainBackNavigation() = runTest {
        val api = waveApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        store.seedWave(historyTracks(), index = 98)
        try {
            repeat(8) { batch ->
                val before = store.state.value.player
                val current = before.currentTrack
                val expected = before.queue.drop((before.index - 64).coerceAtLeast(0)).map { it.id } +
                    (0..3).map { "new-${batch + 1}-$it" }

                store.maybeFetchMoreWaveTracks()
                val after = store.state.first { it.player.queue.last().id == "new-${batch + 1}-3" }

                assertEquals(expected, after.player.queue.map { it.id })
                assertEquals(current, after.player.currentTrack, "Refilling must retain the currently playing track")
                assertEquals(64, after.player.index)
                assertEquals(after.player.queue, after.wave.tracks, "Wave state must release evicted track references too")
                assertTrue(after.player.queue.size <= 70)

                if (batch < 7) {
                    store._state.value = after.copy(player = after.player.copy(index = after.player.queue.lastIndex - 1))
                }
            }
            val expectedPrevious = store.state.value.player.queue[63]
            store.prevTrack()
            assertEquals(expectedPrevious, store.state.value.player.currentTrack)
            assertEquals(63, store.state.value.player.index)
        } finally {
            api.close()
        }
    }

    @Test
    fun exhaustedWaveAdvancesToFirstNewTrackAfterHistoryIsTrimmed() = runTest {
        val api = waveApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        store.seedWave(historyTracks(), index = 99)
        try {
            store.nextTrack()
            val after = store.state.first { it.player.currentTrack?.id == "new-1-0" }

            assertEquals(64, after.player.index)
            assertEquals((36..99).map { "old-$it" } + (0..3).map { "new-1-$it" }, after.player.queue.map { it.id })
            assertEquals(after.player.queue, after.wave.tracks)
            assertTrue(after.player.isPlaying)
            assertFalse(store.pendingWaveAdvance)
            store.prevTrack()
            assertEquals("old-99", store.state.value.player.currentTrack?.id)
        } finally {
            api.close()
        }
    }

    @Test
    fun shuffledRefillTrimsPlayedOrderAndKeepsCurrentPreviousAndUpcomingTracks() = runTest {
        val api = waveApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        val queue = historyTracks()
        store.seedWave(queue, index = 1, order = queue.indices.reversed().toList())
        try {
            store.maybeFetchMoreWaveTracks()
            val after = store.state.first { it.player.queue.last().id == "new-1-3" }

            assertEquals((0..65).map { "old-$it" } + (0..3).map { "new-1-$it" }, after.player.queue.map { it.id })
            assertEquals("old-1", after.player.currentTrack?.id)
            assertEquals((65 downTo 0).toList() + (66..69), store.shuffleOrder)
            assertEquals(after.player.queue.indices.toSet(), store.shuffleOrder.toSet())
            assertEquals(after.player.queue, after.wave.tracks)
            store.prevTrack()
            assertEquals("old-2", store.state.value.player.currentTrack?.id)
            store.nextTrack()
            assertEquals("old-1", store.state.value.player.currentTrack?.id)
            store.nextTrack()
            assertEquals("old-0", store.state.value.player.currentTrack?.id)
            store.nextTrack()
            assertEquals("new-1-0", store.state.value.player.currentTrack?.id)
        } finally {
            api.close()
        }
    }

    @Test
    fun exhaustedShuffledWaveAdvancesWithoutResettingShuffleHistory() = runTest {
        val api = waveApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        val queue = historyTracks()
        store.seedWave(queue, index = 0, order = queue.indices.reversed().toList())
        try {
            store.nextTrack()
            val after = store.state.first { it.player.currentTrack?.id == "new-1-0" }

            assertEquals(64, after.player.index)
            assertEquals((0..63).map { "old-$it" } + (0..3).map { "new-1-$it" }, after.player.queue.map { it.id })
            assertEquals((63 downTo 0).toList() + (64..67), store.shuffleOrder)
            assertEquals(after.player.queue, after.wave.tracks)
            assertTrue(after.player.isPlaying)
            assertFalse(store.pendingWaveAdvance)
            store.prevTrack()
            assertEquals("old-0", store.state.value.player.currentTrack?.id)
        } finally {
            api.close()
        }
    }

    @Test
    fun refillUsesLatestPositionWhenListenerGoesBackWhileRequestIsInFlight() = runTest {
        val requested = CompletableDeferred<Unit>()
        val releaseBatch = CompletableDeferred<Unit>()
        val api = waveApi(StandardTestDispatcher(testScheduler)) {
            requested.complete(Unit)
            releaseBatch.await()
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val queue = historyTracks()
        store.seedWave(queue, index = 98)
        try {
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            requested.await()
            store.selectQueueIndex(20)
            releaseBatch.complete(Unit)
            val after = store.state.first { it.player.queue.last().id == "new-1-3" }

            assertEquals("old-20", after.player.currentTrack?.id)
            assertEquals(20, after.player.index)
            assertEquals(queue.map { it.id } + (0..3).map { "new-1-$it" }, after.player.queue.map { it.id })
            assertEquals(after.player.queue, after.wave.tracks)
        } finally {
            api.close()
        }
    }

    @Test
    fun manualNavigationClearsPendingWaveAdvanceSoInFlightRefillDoesNotYankPlayer() = runTest {
        val requested = CompletableDeferred<Unit>()
        val releaseBatch = CompletableDeferred<Unit>()
        val api = waveApi(StandardTestDispatcher(testScheduler)) {
            requested.complete(Unit)
            releaseBatch.await()
        }
        val store = AppStore(api = api, scope = backgroundScope)
        val queue = historyTracks()
        store.seedWave(queue, index = 99)
        try {
            store.nextTrack()
            assertTrue(store.pendingWaveAdvance)
            runCurrent()
            requested.await()

            store.selectQueueIndex(20)
            assertFalse(store.pendingWaveAdvance)

            releaseBatch.complete(Unit)
            val after = store.state.first { it.player.queue.last().id == "new-1-3" }

            assertEquals("old-20", after.player.currentTrack?.id)
            assertEquals(20, after.player.index)
            assertFalse(store.pendingWaveAdvance)
        } finally {
            releaseBatch.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun playbackUnavailableSkipsTransientOnlineErrorsBeforeOfflineFallback() = runTest {
        val api = waveApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        val queue = List(5) { Track(id = "online-$it", title = "Online $it", durationMs = 180_000L) }
        store.activeWaveStation = "user:onyourwave"
        store.activeWaveSessionId = "history-session"
        store._state.value = store._state.value.copy(
            uid = "42",
            offlineMode = false,
            networkAvailable = true,
            wave = WaveUiState(
                playbackMode = WavePlaybackMode.Online,
                tracks = queue,
                sessionId = "history-session",
                activeStation = "user:onyourwave",
            ),
            player = PlayerUiState(
                queue = queue,
                index = 0,
                isWaveQueue = true,
                isPlaying = true,
            ),
        )
        try {
            // 1st transient error -> stays Online and skips to index 1
            assertTrue(store.waveController.playbackUnavailable(queue[0], IllegalStateException("transient 1")))
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(1, store.state.value.player.index)
            assertEquals(queue.size, store.state.value.player.queue.size)

            // 2nd consecutive transient error -> still stays Online and skips to index 2
            assertTrue(store.waveController.playbackUnavailable(queue[1], IllegalStateException("transient 2")))
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(2, store.state.value.player.index)

            // Playback succeeds -> resets consecutive failure counter
            store.waveController.onOfflineWaveTrackPlaying()

            // Next single transient error -> stays Online again and skips to index 3
            assertTrue(store.waveController.playbackUnavailable(queue[2], IllegalStateException("transient 3")))
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(3, store.state.value.player.index)
        } finally {
            store.release()
            api.close()
        }
    }
}
