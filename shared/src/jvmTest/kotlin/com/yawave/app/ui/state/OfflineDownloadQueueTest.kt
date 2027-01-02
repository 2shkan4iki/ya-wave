package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineCollectionsStore
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.network.OfflineDownloadBridgeUpdate
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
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
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val plusAccount = AccountStatusResult(account = AccountInfo(uid = 999L), plus = PlusInfo(hasPlus = true))
        val store = AppStore(api, backgroundScope, initialAccount = plusAccount)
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

            val restored = AppStore(api, backgroundScope, initialAccount = plusAccount)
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
    fun parallelDownloadsLimitControlsConcurrencyAndNormalizesZeroAndFreeTier() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val tracks = List(5) {
            Track(id = "parallel-concurrency-${UUID.randomUUID()}", title = "Track $it", artists = "Artist")
        }
        val pending = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val plusAccount = AccountStatusResult(account = AccountInfo(uid = 777L), plus = PlusInfo(hasPlus = true))
        val store = AppStore(api, backgroundScope, initialAccount = plusAccount)
        try {
            store.setMaxParallelDownloads(1)
            assertEquals(1, store.state.value.maxParallelDownloads)
            store._state.value = store.state.value.copy(uid = "queue-parallel-test")
            store.downloadTracks(tracks)
            runCurrent()

            assertEquals(tracks.take(1).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(1).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)

            store.setMaxParallelDownloads(3)
            runCurrent()
            assertEquals(tracks.take(3).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(3).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)

            // Zero normalizes to 2 (never Int.MAX_VALUE).
            store.setMaxParallelDownloads(0)
            assertEquals(2, store.state.value.maxParallelDownloads)
            runCurrent()
            // Already-running 3rd job stays active until completion, but no 4th/5th job starts.
            assertEquals(tracks.take(3).mapTo(HashSet()) { it.id }, store.state.value.downloadingTrackIds)
            assertEquals(tracks.drop(3).mapTo(HashSet()) { it.id }, store.state.value.queuedDownloadTrackIds)

            store.cancelAllOfflineDownloads()
            runCurrent()

            // Downgrading to Free caps effective concurrency to 2 even if maxParallelDownloads is 4.
            store.updateAccountStatus(AccountStatusResult(account = AccountInfo(uid = 777L), plus = PlusInfo(hasPlus = false)), verified = true)
            store.setMaxParallelDownloads(4)
            assertEquals(4, store.state.value.maxParallelDownloads)
            store.downloadTracks(tracks)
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

    @Test
    fun albumDownloadResumesRemainingTracksAfterReleaseAndBootstrap() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val uidNum = 900_123L
        val uid = uidNum.toString()
        val albumId = "album-resume-${UUID.randomUUID()}"
        val tracks = List(3) { idx ->
            Track(id = "album-track-$idx-${UUID.randomUUID()}", title = "Album Track $idx", artists = "Artist", albumId = albumId, albumTitle = "Test Album")
        }
        val audioPayload = byteArrayOf(
            0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x0A,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        )
        val track1Gate = CompletableDeferred<Unit>()
        val track2Gate = CompletableDeferred<Unit>()
        val requestedIds = mutableListOf<String>()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"].orEmpty()
                        requestedIds += trackId
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url.startsWith("https://cdn.example/") && url.endsWith(".mp3") -> {
                        val id = url.removePrefix("https://cdn.example/").removeSuffix(".mp3")
                        if (id == tracks[0].id) track1Gate.await()
                        if (id == tracks[1].id) track2Gate.await()
                        respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 0 }
        val firstStore = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        var secondStore: AppStore? = null
        try {
            firstStore.setQuality(0)
            firstStore.setMaxParallelDownloads(1)
            firstStore.downloadTracks(
                tracks = tracks,
                albumMeta = OfflineAlbumMeta(
                    id = albumId,
                    title = "Test Album",
                    artists = "Artist",
                    trackIds = tracks.map { it.id },
                ),
            )
            runCurrent()

            // Immediately persisted album metadata and all 3 pending tracks before completion.
            val initialPersisted = OfflineCollectionsStore.load(uid)
            assertEquals(listOf(albumId), initialPersisted.albums.map { it.id })
            assertEquals(tracks.map { it.id }, initialPersisted.pendingTracks.map { it.id })

            // Finish track 0, pause on track 1, then release mid-album.
            track1Gate.complete(Unit)
            runCurrent()
            assertTrue(OfflineMusicStore.isDownloaded(tracks[0].id, uid))
            assertFalse(OfflineMusicStore.isDownloaded(tracks[1].id, uid))
            assertFalse(OfflineMusicStore.isDownloaded(tracks[2].id, uid))

            firstStore.release()
            runCurrent()
            val midPersisted = OfflineCollectionsStore.load()
            assertEquals(listOf(tracks[1].id, tracks[2].id), midPersisted.pendingTracks.map { it.id })

            // Relaunch fresh AppStore in offline mode first -> pending queue must NOT be wiped.
            val offlineRestart = AppStore(
                api = api,
                scope = backgroundScope,
                initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
                initialNetworkAvailable = false,
                offlineWaveStorage = InMemoryOfflineWaveStore(),
                offlineReactionStorage = InMemoryOfflineReactionStorage(),
            )
            offlineRestart.bootstrap()
            runCurrent()
            assertEquals(listOf(tracks[1].id, tracks[2].id), OfflineCollectionsStore.load().pendingTracks.map { it.id })
            offlineRestart.release()

            // Relaunch fresh AppStore online -> bootstrap() resumes and downloads tracks 1 & 2.
            track2Gate.complete(Unit)
            val restored = AppStore(
                api = api,
                scope = backgroundScope,
                initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
                offlineWaveStorage = InMemoryOfflineWaveStore(),
                offlineReactionStorage = InMemoryOfflineReactionStorage(),
            )
            secondStore = restored
            restored.bootstrap()
            runCurrent()

            assertTrue(OfflineMusicStore.isDownloaded(tracks[0].id, uid))
            assertTrue(OfflineMusicStore.isDownloaded(tracks[1].id, uid))
            assertTrue(OfflineMusicStore.isDownloaded(tracks[2].id, uid))
            assertTrue(OfflineCollectionsStore.load().pendingTracks.isEmpty())
            assertEquals(listOf(albumId), OfflineCollectionsStore.load(uid).albums.map { it.id })
        } finally {
            firstStore.release()
            secondStore?.release()
            runCurrent()
            OfflineMusicStore.clearAccount(uid)
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }

    @Test
    fun automaticOnlyDownloadsDoNotActivateOfflineDownloadBridge() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val uidNum = 900_456L
        val uid = uidNum.toString()
        val track = Track(id = "auto-only-${UUID.randomUUID()}", title = "Auto Track", artists = "Artist")
        val audioPayload = byteArrayOf(
            0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x0A,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        )
        val bridgeUpdates = mutableListOf<OfflineDownloadBridgeUpdate>()
        OfflineDownloadBridge.testObserver = { bridgeUpdates += it }

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> respond(
                        """{"result":{"downloadInfo":{"trackId":"${track.id}","codec":"mp3","url":"https://cdn.example/${track.id}.mp3"}}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    url == "https://cdn.example/${track.id}.mp3" -> respond(
                        content = audioPayload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("audio/mpeg"),
                            HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                        ),
                    )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            store._state.value = store.state.value.copy(autoDownloadListened = true)
            store.onTrackLikedForAutoDownload(track)
            runCurrent()

            assertTrue(OfflineMusicStore.isDownloaded(track.id, uid))
            assertTrue(bridgeUpdates.none { it.isActive }, "Automatic-only downloads must never activate OfflineDownloadBridge")

            // Manual download MUST activate and then deactivate OfflineDownloadBridge.
            val manualTrack = Track(id = "manual-${UUID.randomUUID()}", title = "Manual Track", artists = "Artist")
            val engine2 = MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    val url = req.url.toString()
                    when {
                        req.url.encodedPath.endsWith("/get-file-info") -> respond(
                            """{"result":{"downloadInfo":{"trackId":"${manualTrack.id}","codec":"mp3","url":"https://cdn.example/${manualTrack.id}.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                        url == "https://cdn.example/${manualTrack.id}.mp3" -> respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                        else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            }
            val manualApi = YaMusicApi(HttpClient(engine2), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
            val manualStore = AppStore(
                api = manualApi,
                scope = backgroundScope,
                initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
                offlineWaveStorage = InMemoryOfflineWaveStore(),
                offlineReactionStorage = InMemoryOfflineReactionStorage(),
            )
            try {
                bridgeUpdates.clear()
                manualStore.downloadTrack(manualTrack)
                runCurrent()
                assertTrue(OfflineMusicStore.isDownloaded(manualTrack.id, uid))
                assertTrue(bridgeUpdates.any { it.isActive }, "Manual download must activate OfflineDownloadBridge")
                assertFalse(bridgeUpdates.last().isActive, "Completed manual download must deactivate OfflineDownloadBridge")
            } finally {
                manualStore.release()
                manualApi.close()
            }
        } finally {
            OfflineDownloadBridge.testObserver = null
            store.release()
            runCurrent()
            OfflineMusicStore.clearAccount(uid)
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }
}
