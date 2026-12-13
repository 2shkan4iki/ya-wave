package com.yawave.app.ui.state

import com.yawave.app.network.OfflineCollectionsStore
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineDownloadQueueTest {
    @Test
    fun resumedDownloadsKeepAutomaticFlagsAndPersistManualPromotionBeforeRestart() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val tracks = List(5) {
            Track(id = "pending-${UUID.randomUUID()}", title = "Track $it", artists = "Artist")
        }
        val pending = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api, backgroundScope)
        store.setQuality(1)
        var restarted: AppStore? = null
        try {
            OfflineCollectionsStore.savePendingTracks(
                tracks,
                automaticTrackIds = tracks.drop(1).mapTo(HashSet()) { it.id },
            )
            store._state.value = store.state.value.copy(uid = "queue-test", autoDownloadListened = true)
            store.resumePendingOfflineDownloads()
            runCurrent()

            assertEquals(tracks.take(2).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(2).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)
            assertEquals(
                tracks.associate { it.id to (it != tracks.first()) },
                OfflineCollectionsStore.load().pendingTracks.associate { it.id to it.automatic },
            )

            store.downloadTrack(tracks[1])
            store.downloadTrack(tracks[3])
            val promoted = OfflineCollectionsStore.load().pendingTracks.associate { it.id to it.automatic }
            assertFalse(promoted.getValue(tracks[1].id), "Active manual promotion must be persisted immediately")
            assertFalse(promoted.getValue(tracks[3].id), "Queued manual promotion must be persisted immediately")
            assertTrue(promoted.getValue(tracks[2].id))
            assertTrue(promoted.getValue(tracks[4].id))

            store.release()
            runCurrent()
            assertEquals(promoted, OfflineCollectionsStore.load().pendingTracks.associate { it.id to it.automatic })

            val restored = AppStore(api, backgroundScope)
            restarted = restored
            restored._state.value = restored.state.value.copy(uid = "queue-test", autoDownloadListened = true)
            restored.resumePendingOfflineDownloads()
            runCurrent()
            assertEquals(promoted, OfflineCollectionsStore.load().pendingTracks.associate { it.id to it.automatic })
            assertEquals(tracks.mapTo(HashSet()) { it.id }, restored.state.value.downloadingTrackIds + restored.state.value.queuedDownloadTrackIds)

            restored.cancelAllOfflineDownloads()
            runCurrent()
            assertTrue(OfflineCollectionsStore.load().pendingTracks.isEmpty())
            assertTrue(restored.state.value.downloadingTrackIds.isEmpty())
            assertTrue(restored.state.value.queuedDownloadTrackIds.isEmpty())
        } finally {
            store.release()
            restarted?.release()
            runCurrent()
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }

    @Test
    fun losslessUsesSingleDownloadAndSwitchingQualityAwayStartsSecondImmediately() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val tracks = List(4) {
            Track(id = "quality-concurrency-${UUID.randomUUID()}", title = "Track $it", artists = "Artist")
        }
        val pending = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api, backgroundScope)
        try {
            assertEquals(0, api.quality)
            store._state.value = store.state.value.copy(uid = "queue-quality-test")
            store.downloadTracks(tracks)
            runCurrent()

            assertEquals(tracks.take(1).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(1).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)

            store.setQuality(1)
            runCurrent()
            assertEquals(tracks.take(2).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(2).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)

            store.cancelAllOfflineDownloads()
            runCurrent()
        } finally {
            store.release()
            runCurrent()
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }
}
