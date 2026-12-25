package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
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
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewQueueExpansionTest {

    private fun track(id: String): Track = Track(
        id = id,
        title = "Track $id",
        artists = "Artist $id",
        durationMs = 180_000L,
    )

    @Test
    fun mergeExpandedQueueFindsCurrentTrackInMiddleOfFullList() {
        val currentQueue = listOf(track("p1"), track("t3"))
        val fullTracks = listOf(track("t1"), track("t2"), track("t3"), track("t4"))

        val (merged, idx) = mergeExpandedQueue(currentQueue, currentIndex = 1, fullTracks = fullTracks)

        assertEquals(listOf("t1", "t2", "t3", "t4"), merged.map { it.id })
        assertEquals(2, idx)
    }

    @Test
    fun mergeExpandedQueuePrependsCurrentTrackWhenMissingFromFullList() {
        val currentQueue = listOf(track("custom-1"), track("t2"))
        val fullTracks = listOf(track("t1"), track("t2"), track("t3"))

        val (merged, idx) = mergeExpandedQueue(currentQueue, currentIndex = 0, fullTracks = fullTracks)

        assertEquals(listOf("custom-1", "t1", "t2", "t3"), merged.map { it.id })
        assertEquals(0, idx)
    }

    @Test
    fun mergeExpandedQueueDeduplicatesByIdPreservingOrder() {
        val currentQueue = listOf(track("t2"))
        val fullTracks = listOf(track("t1"), track("t2"), track("t1"), track("t3"), track("t2"))

        val (merged, idx) = mergeExpandedQueue(currentQueue, currentIndex = 0, fullTracks = fullTracks)

        assertEquals(listOf("t1", "t2", "t3"), merged.map { it.id })
        assertEquals(1, idx)
    }

    @Test
    fun mergeExpandedQueueKeepsCurrentQueueWhenFullListIsEmpty() {
        val currentQueue = listOf(track("p1"), track("p2"))

        val (merged, idx) = mergeExpandedQueue(currentQueue, currentIndex = 1, fullTracks = emptyList())

        assertEquals(listOf("p1", "p2"), merged.map { it.id })
        assertEquals(1, idx)
    }

    private fun mockExpansionApi(
        dispatcher: CoroutineDispatcher,
        artistTracksGate: CompletableDeferred<Unit>? = null,
        onArtistTracksRequest: () -> Unit = {},
    ): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { req ->
                val path = req.url.encodedPath
                val body = when {
                    path.endsWith("/artists/42/tracks") -> {
                        onArtistTracksRequest()
                        artistTracksGate?.await()
                        """
                        {
                          "tracks": [
                            {"id":"101","title":"Song 101","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                            {"id":"102","title":"Song 102","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                            {"id":"103","title":"Song 103","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                            {"id":"104","title":"Song 104","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                            {"id":"105","title":"Song 105","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]}
                          ],
                          "pager": {"total": 5}
                        }
                        """.trimIndent()
                    }
                    else -> """{"result":{}}"""
                }
                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    @Test
    fun playOrTogglePreviewQueueTrackExpandsInBackgroundRebuildsShuffleAndReusesExpandedQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var artistRequests = 0
        val gate = CompletableDeferred<Unit>()
        val api = mockExpansionApi(
            dispatcher = dispatcher,
            artistTracksGate = gate,
            onArtistTracksRequest = { artistRequests++ },
        )
        val store = AppStore(api = api, scope = backgroundScope)
        try {
            store.setShuffle(true)
            val preview = listOf(track("102"), track("104"))

            store.playOrTogglePreviewQueueTrack(
                previewTracks = preview,
                startIndex = 0,
                sourceTitle = "Artist 42",
                sourceHeader = "Исполнитель",
                sourceTarget = "artist-tracks:42",
            )
            runCurrent()

            // Immediately plays preview before full track list arrives
            assertEquals(listOf("102", "104"), store.state.value.player.queue.map { it.id })
            assertEquals("102", store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(1, artistRequests)

            gate.complete(Unit)
            runCurrent()

            // Queue expands to full list while keeping track 102 active and rebuilding shuffleOrder
            val playerAfterExpand = store.state.value.player
            assertEquals(listOf("101", "102", "103", "104", "105"), playerAfterExpand.queue.map { it.id })
            assertEquals(1, playerAfterExpand.index)
            assertEquals("102", playerAfterExpand.currentTrack?.id)
            assertEquals(5, store.shuffleOrder.size)
            assertEquals(1, store.shuffleOrder.first())

            // Clicking another preview track jumps inside the already-expanded queue without shrinking or re-fetching
            store.playOrTogglePreviewQueueTrack(
                previewTracks = preview,
                startIndex = 1,
                sourceTitle = "Artist 42",
                sourceHeader = "Исполнитель",
                sourceTarget = "artist-tracks:42",
            )
            runCurrent()

            assertEquals(listOf("101", "102", "103", "104", "105"), store.state.value.player.queue.map { it.id })
            assertEquals(3, store.state.value.player.index)
            assertEquals("104", store.state.value.player.currentTrack?.id)
            assertEquals(1, artistRequests)

            // Clicking the currently playing preview track toggles pause without shrinking
            store.playOrTogglePreviewQueueTrack(
                previewTracks = preview,
                startIndex = 1,
                sourceTitle = "Artist 42",
                sourceHeader = "Исполнитель",
                sourceTarget = "artist-tracks:42",
            )
            runCurrent()

            assertFalse(store.state.value.player.isPlaying)
            assertEquals(listOf("101", "102", "103", "104", "105"), store.state.value.player.queue.map { it.id })
            assertEquals(1, artistRequests)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun playOrTogglePreviewQueueTrackIgnoresStaleExpansionWhenPlaybackGenerationChanges() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val api = mockExpansionApi(dispatcher = dispatcher, artistTracksGate = gate)
        val store = AppStore(api = api, scope = backgroundScope)
        try {
            val preview = listOf(track("102"), track("104"))
            store.playOrTogglePreviewQueueTrack(
                previewTracks = preview,
                startIndex = 0,
                sourceTitle = "Artist 42",
                sourceTarget = "artist-tracks:42",
            )
            runCurrent()

            // User switches to another queue before expansion finishes
            val otherQueue = listOf(track("other-1"), track("other-2"))
            store.playQueue(otherQueue, startIndex = 0, sourceTitle = "Other")
            runCurrent()

            gate.complete(Unit)
            runCurrent()

            assertEquals(listOf("other-1", "other-2"), store.state.value.player.queue.map { it.id })
            assertEquals("other-1", store.state.value.player.currentTrack?.id)
        } finally {
            store.release()
            api.close()
        }
    }
}
