package com.yawave.app.offline

import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.model.Batch
import com.yawave.app.network.model.Track
import com.yawave.app.offline.tinyml.instruction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class OfflineWaveProgramSyncTest {
    @Test
    fun capturesBatchMetadataBeforeFetchAndPreservesConcurrentFields() = runTest {
        val store = InMemoryOfflineWaveStore()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            entered.complete(Unit)
            release.await()
            Result.success(program())
        }, downloads = { emptyList() }, nowMs = { 1234L })
        val pending = async { sync.acceptBatch(batch(listOf(7, -8))) }
        entered.await()
        assertEquals(listOf(7, -8), store.load("42").serverData)
        assertEquals("session-1", store.load("42").serverDataSessionId)
        assertEquals("batch-1", store.load("42").serverDataBatchId)
        val feedback = OfflineWaveFeedback("event", 1, "10", OfflineWaveFeedbackType.Liked)
        store.update("42") {
            it.copy(settings = OfflineWaveSettings(autoWaveEnabled = true), ownership = mapOf("10" to setOf(OfflineTrackOwner.Manual)))
                .withFeedback(feedback)
        }
        release.complete(Unit)
        pending.await()
        val saved = store.load("42")
        assertEquals(program(), saved.program)
        assertNotNull(saved.programHash)
        assertEquals(1234L, saved.programSavedAtMs)
        assertTrue(saved.settings.autoWaveEnabled)
        assertEquals(setOf(OfflineTrackOwner.Manual), saved.ownership["10"])
        assertEquals(listOf(feedback), saved.feedback)
        sync.acceptBatch(batch(null))
        assertEquals(listOf(7, -8), store.load("42").serverData)
    }

    @Test
    fun newSessionWithoutDataClearsPreviousSessionDataAndMetadata() = runTest {
        val store = InMemoryOfflineWaveStore()
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            Result.failure(IllegalStateException("unavailable"))
        }, downloads = { emptyList() })
        sync.acceptBatch(batch(listOf(7, -8)))
        val previous = store.load("42")
        sync.acceptBatch(batch(null).copy(batchId = "batch-2"))
        assertEquals(previous, store.load("42"))

        sync.acceptBatch(batch(null).copy(session = "session-2", batchId = "batch-3"))
        assertEquals(
            previous.copy(serverData = emptyList(), serverDataSessionId = "", serverDataBatchId = ""),
            store.load("42"),
        )
    }

    @Test
    fun classifiesOwnersAsStableUniqueListsWithIndependentLimits() = runTest {
        val store = InMemoryOfflineWaveStore()
        var captured: Triple<List<String>, List<String>, List<String>>? = null
        val all = listOf(
            meta("both", OfflineTrackOwner.AutoLikes, OfflineTrackOwner.AutoWave, OfflineTrackOwner.Manual),
            meta("wave", OfflineTrackOwner.AutoWave),
            meta("manual", OfflineTrackOwner.Manual),
            meta("both", OfflineTrackOwner.AutoLikes),
            meta("other-account", OfflineTrackOwner.AutoLikes).copy(accountUid = "43"),
        ) + (0..10_004).map { meta("like-$it", OfflineTrackOwner.AutoLikes) }
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { likes, wave, manual ->
            captured = Triple(likes, wave, manual)
            Result.failure(IllegalStateException("unavailable"))
        }, downloads = { all })
        sync.acceptBatch(batch(null))
        val lists = assertNotNull(captured)
        assertEquals(listOf("both") + (0..9_998).map { "like-$it" }, lists.first)
        assertEquals(listOf("both", "wave"), lists.second)
        assertEquals(listOf("both", "manual"), lists.third)
    }

    @Test
    fun refreshesAtTwentyFourHoursAndRefreshesTimestampForSameProgram() = runTest {
        val store = InMemoryOfflineWaveStore()
        var now = 1_000L
        var calls = 0
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            calls++
            Result.success(program())
        }, downloads = { emptyList() }, nowMs = { now })
        sync.acceptBatch(batch(null))
        assertEquals(1, calls)
        now += 86_400_000L - 1
        sync.acceptBatch(batch(null))
        assertEquals(1, calls)
        now++
        sync.acceptBatch(batch(null))
        assertEquals(2, calls)
        assertEquals(now, store.load("42").programSavedAtMs)
        sync.acceptBatch(batch(null))
        assertEquals(2, calls)
        store.update("42") { it.copy(programHash = null) }
        sync.acceptBatch(batch(null))
        assertEquals(3, calls)
    }

    @Test
    fun failedOrInvalidRefreshRetainsProgramAndUsesFiveMinuteCooldown() = runTest {
        for (invalid in listOf(false, true)) {
            val store = InMemoryOfflineWaveStore()
            TinyMlOfflineRecommender(store, "42", nowMs = { 1_000L }).installProgram(program())
            val old = store.load("42")
            var now = 86_401_000L
            var calls = 0
            val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
                calls++
                if (invalid) Result.success(listOf(1, 2, 3))
                else Result.failure(IllegalStateException("unavailable"))
            }, downloads = { emptyList() }, nowMs = { now })
            sync.acceptBatch(batch(null))
            sync.acceptBatch(batch(null))
            now += 299_999L
            sync.acceptBatch(batch(null))
            assertEquals(1, calls)
            now++
            sync.acceptBatch(batch(null))
            assertEquals(2, calls)
            assertEquals(old, store.load("42"))
        }
    }

    @Test
    fun stoppedPolicyPreventsCaptureAndFetchedProgramPersistence() = runTest {
        val store = InMemoryOfflineWaveStore()
        var allowed = false
        var calls = 0
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            calls++
            allowed = false
            Result.success(program())
        }, downloads = { emptyList() }, canFetch = { allowed })
        sync.acceptBatch(batch(listOf(1)))
        assertEquals(0, calls)
        assertEquals(OfflineWaveSnapshot(), store.load("42"))
        allowed = true
        sync.acceptBatch(batch(listOf(2)))
        assertEquals(1, calls)
        val captured = store.load("42")
        assertEquals(listOf(2), captured.serverData)
        assertTrue(captured.program.isEmpty())
    }

    @Test
    fun policyIsCheckedInsideAtomicProgramUpdate() = runTest {
        val delegate = InMemoryOfflineWaveStore()
        var allowed = true
        var updates = 0
        val store = object : OfflineWaveStore by delegate {
            override suspend fun update(
                uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot,
            ): OfflineWaveSnapshot {
                if (++updates == 2) allowed = false
                return delegate.update(uid, transform)
            }
        }
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            Result.success(program())
        }, downloads = { emptyList() }, canFetch = { allowed })
        sync.acceptBatch(batch(null))
        assertEquals(OfflineWaveSnapshot(), delegate.load("42"))
    }

    @Test
    fun staleInvocationCannotPersistFetchedProgram() = runTest {
        val store = InMemoryOfflineWaveStore()
        var current = true
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            current = false
            Result.success(program())
        }, downloads = { emptyList() })
        sync.acceptBatch(batch(null), isCurrent = { current })
        assertEquals(OfflineWaveSnapshot(), store.load("42"))
        sync.acceptBatch(batch(listOf(3)), isCurrent = { current })
        assertEquals(OfflineWaveSnapshot(), store.load("42"))
    }

    @Test
    fun timeoutRetainsOldProgramAndCancellationPropagates() = runTest {
        val store = InMemoryOfflineWaveStore()
        TinyMlOfflineRecommender(store, "42", nowMs = { 0L }).installProgram(program())
        val old = store.load("42")
        var calls = 0
        val sync = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            calls++
            delay(10_001L)
            Result.success(program(1))
        }, downloads = { emptyList() }, nowMs = { 86_400_000L })
        sync.acceptBatch(batch(null))
        sync.acceptBatch(batch(null))
        assertEquals(1, calls)
        assertEquals(old, store.load("42"))
        val cancelled = OfflineWaveProgramSync(store, "42", executionDispatcher = StandardTestDispatcher(testScheduler), fetchProgram = { _, _, _ ->
            throw CancellationException("cancelled")
        }, downloads = { emptyList() }, nowMs = { 86_400_000L })
        assertFailsWith<CancellationException> { cancelled.acceptBatch(batch(null)) }
    }

    @Test
    fun apiProtectionExceptionHonorsLongerRetryAtCooldown() = runTest {
        val store = InMemoryOfflineWaveStore()
        var now = 10_000L
        var calls = 0
        val sync = OfflineWaveProgramSync(
            store,
            "42",
            executionDispatcher = StandardTestDispatcher(testScheduler),
            fetchProgram = { _, _, _ ->
                calls++
                Result.failure(
                    ApiProtectionException.RateLimited(
                        message = "429",
                        retryAfterMs = 900_000L,
                        retryAtEpochMs = now + 900_000L,
                    ),
                )
            },
            downloads = { emptyList() },
            nowMs = { now },
        )
        sync.acceptBatch(batch(null))
        assertEquals(1, calls)
        now += 300_000L
        sync.acceptBatch(batch(null))
        assertEquals(1, calls, "Must honor retryAtEpochMs beyond default 5-minute cooldown")
        now += 600_000L
        sync.acceptBatch(batch(null))
        assertEquals(2, calls)
    }

    @Test
    fun subscriptionRequiredBacksOffForTwentyFourHours() = runTest {
        val store = InMemoryOfflineWaveStore()
        var now = 10_000L
        var calls = 0
        val sync = OfflineWaveProgramSync(
            store,
            "42",
            executionDispatcher = StandardTestDispatcher(testScheduler),
            fetchProgram = { _, _, _ ->
                calls++
                Result.failure(ApiProtectionException.SubscriptionRequired("no-plus"))
            },
            downloads = { emptyList() },
            nowMs = { now },
        )
        sync.acceptBatch(batch(null))
        assertEquals(1, calls)
        now += 86_400_000L - 1L
        sync.acceptBatch(batch(null))
        assertEquals(1, calls, "Must back off for 24h on SubscriptionRequired")
        now++
        sync.acceptBatch(batch(null))
        assertEquals(2, calls)
    }

    private fun batch(data: List<Int>?) = Batch(
        tracks = listOf(Track(id = "10", title = "Song")), liked = emptyList(), batchId = "batch-1",
        session = "session-1", offlineRecommenderData = data,
    )

    private fun meta(id: String, vararg owners: OfflineTrackOwner) =
        OfflineTrackMeta(id = id, fileName = id, title = id, owners = owners.toSet(), accountUid = "42")

    private fun program(marker: Int = 0): List<Int> {
        val words = IntArray(136)
        words[0] = 0x54455336; words[8] = 4096; words[9] = 1800; words[10] = 1801
        words[11] = 128; words[12] = 1024; words[13] = 3900
        words[14] = 4224; words[15] = 4232; words[16] = 1802
        words[17] = 63; words[18] = 4; words[62] = 4095; words[72] = marker
        repeat(4) { index ->
            words[63 + index] = 4224 + index * 2
            words[128 + index * 2] = instruction(26, 0)
        }
        return words.toList()
    }
}
