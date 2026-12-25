package com.yawave.app.offline

import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineReserveRuntimeTest {
    private class Catalog : OfflineReserveCatalog {
        val tracks = mutableMapOf<String, OfflineTrackMeta>()
        val discarded = mutableListOf<String>()
        override fun loadIndex(): List<OfflineTrackMeta> = tracks.values.toList()
        override fun isDownloaded(trackId: String): Boolean = trackId in tracks
        override fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean {
            val track = tracks[trackId] ?: return false
            tracks[trackId] = track.withOwners(track.owners + owner)
            return true
        }
        override fun removeAutomaticOwners(trackId: String): Boolean { tracks.remove(trackId); return true }
        override fun importDownload(download: OfflineReserveDownload): Result<Unit> = runCatching { tracks[download.meta.id] = download.meta }
        override fun discardStaged(path: String) { discarded += path }
    }

    @Test
    fun enablingWaveQueuesPreviouslyOfferedTracksAndNewOffersWakeImmediately() = runTest {
        val store = InMemoryOfflineWaveStore()
        store.update("42") { it.copy(settings = OfflineWaveSettings(autoWaveEnabled = false, autoLikesEnabled = false)) }
        val catalog = Catalog()
        val api = YaMusicApi(client = HttpClient(MockEngine { respond("{}") }))
        var changes = 0
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true },
            catalog = catalog, onCatalogChanged = { changes++ },
            downloader = { track, owner ->
                OfflineReserveDownload(OfflineTrackMeta(id = track.id, title = track.title, sizeBytes = 1L, accountUid = "42", owners = setOf(owner)), "stage")
            },
        )
        runtime.start()
        runtime.offerWave(listOf(Track(id = "one", title = "One")))
        runCurrent()
        assertTrue(catalog.tracks.isEmpty())
        runtime.updateSettings { it.copy(autoWaveEnabled = true) }
        runCurrent()
        assertTrue("one" in catalog.tracks)
        runtime.offerWave(listOf(Track(id = "two", title = "Two")))
        runCurrent()
        assertTrue("two" in catalog.tracks, "A new batch must wake the running coordinator without waiting for its retry timer")
        assertEquals(2, changes)
        runtime.close()
        api.client.close()
    }

    @Test
    fun unlikePrunesDurableLikesJobsWhilePreservingOtherOwners() = runTest {
        val store = InMemoryOfflineWaveStore()
        val jobs = listOf(
            OfflineWaveDownloadJob("unliked", OfflineTrackOwner.AutoLikes),
            OfflineWaveDownloadJob("kept", OfflineTrackOwner.AutoLikes),
            OfflineWaveDownloadJob("unliked", OfflineTrackOwner.AutoWave),
            OfflineWaveDownloadJob("unliked", OfflineTrackOwner.Manual),
        )
        store.update("42") { it.copy(downloadJobs = jobs) }
        val api = YaMusicApi(client = HttpClient(MockEngine { error("Paused runtime must not fetch likes") }))
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { false }, isAccountActive = { true }, catalog = Catalog(),
        )
        runtime.offerLikes(listOf("kept"))
        runCurrent()
        assertEquals(jobs.drop(1), store.load("42").downloadJobs)
        runtime.offerLikes(emptyList())
        runCurrent()
        assertEquals(jobs.drop(2), store.load("42").downloadJobs)
        runtime.close()
        api.client.close()
    }

    @Test
    fun unlikeDuringMetadataFetchCannotRestoreObsoleteLikesJobs() = runTest {
        val store = InMemoryOfflineWaveStore()
        store.update("42") { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val api = YaMusicApi(client = HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                started.complete(Unit)
                withContext(NonCancellable) { response.await() }
                respond("""{"result":[{"id":"unliked","title":"Unliked"}]}""")
            }
        }))
        val catalog = Catalog()
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true }, catalog = catalog,
            downloader = { _, _ -> error("An unliked track must not download") },
        )
        runtime.offerLikes(listOf("unliked"))
        runCurrent()
        assertTrue(started.isCompleted)
        runtime.offerLikes(emptyList())
        response.complete(Unit)
        runCurrent()
        assertTrue(store.load("42").downloadJobs.isEmpty())
        assertTrue(catalog.tracks.isEmpty())
        runtime.close()
        api.client.close()
    }

    @Test
    fun unlikeDuringAudioTransferDiscardsCompletedStagingWithoutPublishing() = runTest {
        val store = InMemoryOfflineWaveStore()
        store.update("42") { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        val api = YaMusicApi(client = HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { respond("""{"result":[{"id":"unliked","title":"Unliked"}]}""") }
        }))
        val catalog = Catalog()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true }, catalog = catalog,
            downloader = { track, owner ->
                started.complete(Unit)
                release.await()
                OfflineReserveDownload(OfflineTrackMeta(track.id, track.title, owners = setOf(owner)), "unliked-stage")
            },
        )
        runtime.offerLikes(listOf("unliked"))
        runCurrent()
        assertTrue(started.isCompleted)
        runtime.offerLikes(emptyList())
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertTrue(store.load("42").downloadJobs.isEmpty())
        assertTrue(catalog.tracks.isEmpty())
        assertEquals(listOf("unliked-stage"), catalog.discarded)
        runtime.close()
        api.client.close()
    }

    @Test
    fun clearingOrRemovingPendingDownloadsCancelsTransferAndPreservesSettings() = runTest {
        for (clearAll in listOf(false, true)) {
            val store = InMemoryOfflineWaveStore()
            val settings = OfflineWaveSettings(autoWaveEnabled = true, autoLikesEnabled = true)
            val pending = listOf(
                OfflineWaveDownloadJob("active", OfflineTrackOwner.AutoWave, track = OfflineTrackMeta("active", "Active")),
                OfflineWaveDownloadJob("later", OfflineTrackOwner.AutoLikes, retryAfterMs = Long.MAX_VALUE, track = OfflineTrackMeta("later", "Later")),
            )
            store.update("42") { it.copy(settings = settings, downloadJobs = pending) }
            val api = YaMusicApi(client = HttpClient(MockEngine { error("No metadata fetch expected") }))
            val catalog = Catalog()
            val started = CompletableDeferred<Unit>()
            val runtime = OfflineReserveRuntime(
                "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true }, catalog = catalog,
                downloader = { track, _ ->
                    started.complete(Unit)
                    try { CompletableDeferred<Unit>().await() } catch (_: CancellationException) { }
                    OfflineReserveDownload(OfflineTrackMeta(track.id, track.title), "cancelled-stage")
                },
            )
            runtime.start()
            runCurrent()
            assertTrue(started.isCompleted)
            if (clearAll) runtime.clearPending() else runtime.removePending("active")
            runCurrent()
            val snapshot = store.load("42")
            assertEquals(settings, snapshot.settings)
            assertEquals(if (clearAll) emptyList() else pending.drop(1), snapshot.downloadJobs)
            assertTrue(catalog.tracks.isEmpty())
            assertEquals(listOf("cancelled-stage"), catalog.discarded)
            runtime.close()
            api.client.close()
        }
    }

    @Test
    fun disablingDuringTransferCancelsItAndDropsDisabledJobs() = runTest {
        val store = InMemoryOfflineWaveStore()
        store.update("42") { it.copy(settings = OfflineWaveSettings(autoWaveEnabled = true)) }
        val catalog = Catalog()
        val api = YaMusicApi(client = HttpClient(MockEngine { respond("{}") }))
        val started = CompletableDeferred<Unit>()
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true }, catalog = catalog,
            downloader = { _, _ -> started.complete(Unit); CompletableDeferred<OfflineReserveDownload>().await() },
        )
        runtime.start()
        runtime.offerWave(listOf(Track(id = "one", title = "One")))
        runCurrent()
        assertTrue(started.isCompleted)
        runtime.updateSettings { it.copy(autoWaveEnabled = false) }
        runCurrent()
        assertFalse(store.load("42").settings.autoWaveEnabled)
        assertTrue(store.load("42").downloadJobs.isEmpty())
        assertTrue(catalog.tracks.isEmpty())
        runtime.close()
        api.client.close()
    }

    @Test
    fun fetchPendingLikesStopsChunkLoopImmediatelyOnApiProtectionFailure() = runTest {
        val store = InMemoryOfflineWaveStore()
        store.update("42") { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        var trackRequests = 0
        val api = YaMusicApi(
            client = HttpClient(
                MockEngine.create {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler {
                        trackRequests++
                        respond(
                            """{"error":{"name":"too-many-requests"}}""",
                            status = HttpStatusCode.TooManyRequests,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.RetryAfter to listOf("120"),
                            ),
                        )
                    }
                },
            ),
        ).apply { offlineMode = false }
        val runtime = OfflineReserveRuntime(
            "42", api, backgroundScope, store, canRun = { true }, isAccountActive = { true }, catalog = Catalog(),
        )
        runtime.offerLikes((1..250).map { "t-$it" })
        runCurrent()
        assertEquals(1, trackRequests, "Must stop chunk loop immediately after HTTP 429")
        runtime.close()
        api.client.close()
    }
}
