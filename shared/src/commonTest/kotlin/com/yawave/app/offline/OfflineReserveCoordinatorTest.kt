package com.yawave.app.offline

import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineReserveCoordinatorTest {
    private class Catalog : OfflineReserveCatalog {
        val tracks = linkedMapOf<String, OfflineTrackMeta>()
        val discarded = mutableListOf<String>()
        var failImport = false
        var failedRemovals = 0
        var disappearBeforeRemoval = false
        override fun loadIndex(): List<OfflineTrackMeta> = tracks.values.toList()
        override fun isDownloaded(trackId: String): Boolean = trackId in tracks
        override fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean {
            val previous = tracks[trackId] ?: return false
            tracks[trackId] = previous.withOwners(previous.owners + owner)
            return true
        }
        override fun removeAutomaticOwners(trackId: String): Boolean {
            if (disappearBeforeRemoval) {
                tracks.remove(trackId)
                return false
            }
            if (failedRemovals > 0) {
                failedRemovals--
                return false
            }
            val previous = tracks[trackId] ?: return true
            if (previous.hasManualOwnership) tracks[trackId] = previous.withOwners(setOf(OfflineTrackOwner.Manual))
            else tracks.remove(trackId)
            return true
        }
        override fun importDownload(download: OfflineReserveDownload): Result<Unit> = runCatching {
            check(!failImport)
            tracks[download.meta.id] = download.meta.preservingOwners(tracks[download.meta.id])
        }
        override fun discardStaged(path: String) { discarded += path }
    }

    private fun meta(id: String, size: Long = 40L, owners: Set<OfflineTrackOwner> = setOf(OfflineTrackOwner.AutoWave), uid: String = "42", age: Long = 1L) =
        OfflineTrackMeta(id = id, title = "Track $id", sizeBytes = size, savedAtMs = age, owners = owners, accountUid = uid)

    private suspend fun enable(store: OfflineWaveStore, wave: Boolean = true, likes: Boolean = false, quota: Long = 100L) {
        store.update("42") { it.copy(settings = OfflineWaveSettings(wave, likes, quota)) }
    }

    @Test
    fun foregroundAndBackgroundCoordinatorsTransferEachJobOnlyOnce() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog()
        val release = CompletableDeferred<Unit>()
        var downloads = 0
        val download: suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload = { track, _ ->
            downloads++
            release.await()
            OfflineReserveDownload(meta(track.id), "stage")
        }
        val foreground = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, downloader = download,
        )
        val background = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, downloader = download,
        )
        foreground.offerTracks(listOf(Track(id = "one", title = "One")), OfflineTrackOwner.AutoWave)
        val first = async { foreground.runPending() }
        runCurrent()
        val second = async { background.runPending() }
        runCurrent()
        val startedBeforeRelease = downloads
        release.complete(Unit)
        val completed = first.await().completed + second.await().completed
        assertEquals(1, startedBeforeRelease, "UI and OS workers must share a transfer lock")
        assertEquals(1, downloads)
        assertEquals(1, completed)
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun autoDownloadRequiresSeparateOptInAndDeduplicatesDurableJobs() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store, wave = false, likes = false)
        val catalog = Catalog()
        var downloads = 0
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, nowMs = { 10L },
            downloader = { track, _ -> downloads++; OfflineReserveDownload(meta(track.id), "stage-${track.id}") },
        )
        val track = Track(id = "1", title = "One")
        assertEquals(0, coordinator.offerTracks(listOf(track), OfflineTrackOwner.AutoWave))
        enable(store)
        assertEquals(0, coordinator.offerTracks(listOf(track), OfflineTrackOwner.AutoLikes))
        assertEquals(1, coordinator.offerTracks(listOf(track, track), OfflineTrackOwner.AutoWave))
        assertEquals(0, coordinator.offerTracks(listOf(track), OfflineTrackOwner.AutoWave))
        assertEquals(1, coordinator.runPending().completed)
        assertEquals(1, downloads)
        assertTrue(store.load("42").downloadJobs.isEmpty())
        assertEquals(setOf(OfflineTrackOwner.AutoWave), store.load("42").ownership["1"])
    }

    @Test
    fun quotaRotatesOldAutomaticFilesAndPreservesManualAndOtherAccount() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply {
            tracks["old"] = meta("old", size = 80L)
            tracks["manual"] = meta("manual", size = 200L, owners = setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave))
            tracks["other"] = meta("other", size = 80L, uid = "43")
        }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, nowMs = { 10L },
            downloader = { track, _ -> OfflineReserveDownload(meta(track.id), "staged") },
        )
        coordinator.offerTracks(listOf(Track(id = "new", title = "New")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().completed)
        assertFalse("old" in catalog.tracks)
        assertTrue("manual" in catalog.tracks)
        assertTrue("other" in catalog.tracks)
        assertTrue("new" in catalog.tracks)
    }

    @Test
    fun manyLikesFillFreeQuotaWithoutRotatingTheExistingReserve() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store, wave = false, likes = true)
        val catalog = Catalog().apply { tracks["old"] = meta("old", size = 60L) }
        var downloads = 0
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { track, _ -> downloads++; OfflineReserveDownload(meta(track.id, size = 20L), "stage-${track.id}") },
        )
        coordinator.offerTracks((1..100).map { Track(id = "like-$it", title = "Like $it") }, OfflineTrackOwner.AutoLikes)
        val result = coordinator.runPending()
        assertEquals(2, result.completed)
        assertEquals(2, downloads)
        assertTrue(result.likesQuotaReached)
        assertEquals(setOf("old", "like-1", "like-2"), catalog.tracks.keys)
        assertEquals(100L, catalog.tracks.values.sumOf { it.sizeBytes })
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun likeThatExceedsFreeSpaceDiscardsStagingAndDropsTheRemainingLikes() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store, wave = false, likes = true)
        val catalog = Catalog().apply { tracks["old"] = meta("old", size = 80L) }
        var downloads = 0
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { track, _ -> downloads++; OfflineReserveDownload(meta(track.id, size = 40L), "stage-${track.id}") },
        )
        coordinator.offerTracks((1..100).map { Track(id = "like-$it", title = "Like $it") }, OfflineTrackOwner.AutoLikes)
        val result = coordinator.runPending()
        assertEquals(0, result.completed)
        assertEquals(1, downloads)
        assertTrue(result.likesQuotaReached)
        assertEquals(setOf("old"), catalog.tracks.keys)
        assertEquals(listOf("stage-like-1"), catalog.discarded)
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun pinnedFileAddsAutoOwnershipWithoutDownloadAndDisablingDropsPendingWork() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply { tracks["1"] = meta("1", owners = setOf(OfflineTrackOwner.Manual)) }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { _, _ -> error("An existing local file must be reused") },
        )
        coordinator.offerTracks(listOf(Track(id = "1", title = "One")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().completed)
        assertEquals(setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave), catalog.tracks.getValue("1").owners)
        coordinator.offerTracks(listOf(Track(id = "2", title = "Two")), OfflineTrackOwner.AutoWave)
        enable(store, wave = false)
        coordinator.runPending()
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun failedImportKeepsWorkingReserveAndDurableJobRetriesAfterRestart() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply { tracks["old"] = meta("old", size = 80L); failImport = true }
        var now = 10L
        val downloader: suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload = { track, _ -> OfflineReserveDownload(meta(track.id), "stage") }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, nowMs = { now }, downloader = downloader,
        )
        coordinator.offerTracks(listOf(Track(id = "new", title = "New")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().failed)
        assertTrue("old" in catalog.tracks)
        assertEquals(1, store.load("42").downloadJobs.single().attempts)
        assertEquals(listOf("stage"), catalog.discarded)
        assertEquals(0, coordinator.runPending().failed, "Retry waits until the persisted deadline")
        catalog.failImport = false
        now = 120_000L
        val restarted = OfflineReserveCoordinator(uid = "42", store = store, catalog = catalog, nowMs = { now }, downloader = downloader)
        assertEquals(1, restarted.runPending().completed)
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun retryAfterImportedAudioReconcilesQuotaBeforeCompleting() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply {
            tracks["old"] = meta("old", size = 80L)
            failedRemovals = 1
        }
        var now = 10L
        var downloads = 0
        val downloader: suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload = { track, _ ->
            downloads++
            OfflineReserveDownload(meta(track.id, age = 2L), "stage")
        }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, nowMs = { now }, downloader = downloader,
        )
        coordinator.offerTracks(listOf(Track(id = "new", title = "New")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().failed)
        assertEquals(setOf("old", "new"), catalog.tracks.keys)
        assertEquals(1, store.load("42").downloadJobs.size)

        now = 120_000L
        val restarted = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, nowMs = { now }, downloader = downloader,
        )
        assertEquals(1, restarted.runPending().completed)
        assertEquals(1, downloads, "The published download must be reused after eviction retries")
        assertEquals(setOf("new"), catalog.tracks.keys)
        assertTrue(catalog.tracks.values.sumOf { it.sizeBytes } <= 100L)
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun evictionToleratesVictimRemovedAfterPlanning() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply {
            tracks["old"] = meta("old", size = 80L)
            disappearBeforeRemoval = true
        }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { track, _ -> OfflineReserveDownload(meta(track.id, age = 2L), "stage") },
        )
        coordinator.offerTracks(listOf(Track(id = "new", title = "New")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().completed)
        assertEquals(setOf("new"), catalog.tracks.keys)
        assertTrue(store.load("42").downloadJobs.isEmpty())
    }

    @Test
    fun cancelledOrChangedAccountCannotPublishAndJobsSurvive() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var active = true
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, isAccountActive = { active },
            downloader = { track, _ -> started.complete(Unit); release.await(); OfflineReserveDownload(meta(track.id), "stage") },
        )
        coordinator.offerTracks(listOf(Track(id = "1", title = "One")), OfflineTrackOwner.AutoWave)
        val running = async { coordinator.runPending() }
        runCurrent()
        started.await()
        active = false
        release.complete(Unit)
        runCurrent()
        assertTrue(running.await().cancelled)
        assertTrue(catalog.tracks.isEmpty())
        assertEquals(1, store.load("42").downloadJobs.size)
        assertEquals(listOf("stage"), catalog.discarded)
        assertEquals(OfflineWaveSnapshot(), store.load("43"))
    }

    @Test
    fun oversizedDownloadDoesNotEvictReserve() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply { tracks["old"] = meta("old", size = 80L) }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { track, _ -> OfflineReserveDownload(meta(track.id, size = 101L), "stage") },
        )
        coordinator.offerTracks(listOf(Track(id = "large", title = "Large")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().failed)
        assertEquals(setOf("old"), catalog.tracks.keys)
    }

    @Test
    fun explicitCancellationRetainsJobForFutureRuntime() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val started = CompletableDeferred<Unit>()
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = Catalog(),
            downloader = { _, _ -> started.complete(Unit); CompletableDeferred<OfflineReserveDownload>().await() },
        )
        coordinator.offerTracks(listOf(Track(id = "1", title = "One")), OfflineTrackOwner.AutoWave)
        val running = async { coordinator.runPending() }
        runCurrent()
        started.await()
        coordinator.cancel()
        runCurrent()
        assertTrue(running.await().cancelled)
        assertEquals(0, store.load("42").downloadJobs.single().attempts)
    }

    @Test
    fun completedStagingFileIsDiscardedWhenCancellationWinsAwaitDelivery() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog()
        lateinit var coordinator: OfflineReserveCoordinator
        coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { track, _ ->
                coordinator.cancel()
                OfflineReserveDownload(meta(track.id), "completed-stage")
            },
        )
        coordinator.offerTracks(listOf(Track(id = "one", title = "One")), OfflineTrackOwner.AutoWave)
        assertTrue(coordinator.runPending().cancelled)
        assertTrue(catalog.tracks.isEmpty())
        assertEquals(listOf("completed-stage"), catalog.discarded)
        assertEquals(1, store.load("42").downloadJobs.size)
    }

    @Test
    fun sameTrackInAnotherAccountCannotBeOverwritten() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog().apply { tracks["1"] = meta("1", uid = "43") }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog,
            downloader = { _, _ -> error("Other account cache must remain isolated") },
        )
        coordinator.offerTracks(listOf(Track(id = "1", title = "One")), OfflineTrackOwner.AutoWave)
        assertEquals(1, coordinator.runPending().failed)
        assertEquals("43", catalog.tracks.getValue("1").accountUid)
        assertEquals(1, store.load("42").downloadJobs.size)
    }

    @Test
    fun loweringQuotaTrimsExistingReserveWithoutDownloading() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store, quota = 60L)
        val catalog = Catalog().apply {
            tracks["old"] = meta("old", size = 40L, age = 1L)
            tracks["new"] = meta("new", size = 40L, age = 2L)
            tracks["manual"] = meta("manual", size = 100L, owners = setOf(OfflineTrackOwner.Manual))
        }
        val coordinator = OfflineReserveCoordinator(
            uid = "42", store = store, catalog = catalog, downloader = { _, _ -> error("No downloads required") },
        )
        assertEquals(1, coordinator.trimToQuota())
        assertEquals(setOf("new", "manual"), catalog.tracks.keys)
    }

    @Test
    fun apiProtectionFailureStopsLoopImmediatelyAndPersistsCooldown() = runTest {
        val store = InMemoryOfflineWaveStore()
        enable(store)
        val catalog = Catalog()
        var attempts = 0
        val cooldownUntil = 300_000L
        val coordinator = OfflineReserveCoordinator(
            uid = "42",
            store = store,
            catalog = catalog,
            nowMs = { 10_000L },
            downloader = { _, _ ->
                attempts++
                throw ApiProtectionException.RateLimited(
                    message = "429",
                    retryAfterMs = 290_000L,
                    retryAtEpochMs = cooldownUntil,
                )
            },
        )
        coordinator.offerTracks(
            listOf(Track(id = "one", title = "One"), Track(id = "two", title = "Two")),
            OfflineTrackOwner.AutoWave,
        )
        val firstRun = coordinator.runPending()
        assertEquals(1, attempts, "Must stop loop immediately on 429/403")
        assertEquals(1, firstRun.failed)
        assertEquals(cooldownUntil, firstRun.blockedUntilMs)
        val saved = store.load("42")
        assertEquals(cooldownUntil, saved.apiCooldownUntilMs)
        assertEquals(ProtectionEventKind.RateLimited.name, saved.apiCooldownKind)
        assertEquals(cooldownUntil, saved.downloadJobs.first { it.trackId == "one" }.retryAfterMs)

        // Subsequent run while cooldown is active skips without calling downloader
        val blockedRun = coordinator.runPending()
        assertEquals(1, attempts)
        assertEquals(cooldownUntil, blockedRun.blockedUntilMs)
    }
}
