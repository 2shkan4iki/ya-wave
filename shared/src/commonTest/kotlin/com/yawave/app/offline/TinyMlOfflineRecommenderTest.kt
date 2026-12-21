package com.yawave.app.offline

import com.yawave.app.network.model.Track
import com.yawave.app.offline.tinyml.instruction
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class TinyMlOfflineRecommenderTest {
    private val tracks = (501..505).map { Track(id = it.toString(), title = "Track $it") }

    @Test
    fun missingProgramFallsBackWithoutDispatchingVmWork() = runTest {
        val noVmWork = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                error("A missing program must not dispatch VM work")
            }
        }
        val recommender = TinyMlOfflineRecommender(InMemoryOfflineWaveStore(), "42", executionDispatcher = noVmWork)

        assertEquals(tracks.first(), recommender.next(listOf(tracks.first())))
    }

    @Test
    fun startsOnceAndKeepsQueuedPairWhenCandidatesChange() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42", nowMs = { 1234L })
        recommender.installProgram(program())

        assertEquals("501", recommender.next(tracks)?.id)
        assertEquals("502", recommender.next(tracks.reversed())?.id)
        assertEquals("503", recommender.next(tracks)?.id)
        val state = store.load("42")
        assertEquals(1, state.machineState[START_RUNS])
        assertEquals(2, state.machineState[NEXT_RUNS])
        assertEquals(listOf(502, 503), state.machineState.subList(NEXT_ARGS, NEXT_ARGS + 2))
        assertEquals(state.programHash, state.machineStateProgramHash)
        assertEquals(1234L, state.programSavedAtMs)
    }

    @Test
    fun returnedTracksAndCallbacksKeepTheirOriginalBatchWhileNextTrackIsQueued() = runTest {
        val store = InMemoryOfflineWaveStore()
        val batches = mutableListOf<String>()
        val recommender = TinyMlOfflineRecommender(store, "42", onBatch = { _, batch -> batches.add(batch) })
        recommender.installProgram(program(startBatch = "start-batch", nextBatch = "next-batch"))

        val selected = List(3) { recommender.next(tracks) }

        assertEquals(listOf("501", "502", "503"), selected.map { it?.id })
        assertEquals(listOf("start-batch", "start-batch", "next-batch"), selected.map { it?.batchId })
        assertEquals(listOf("start-batch", "start-batch", "next-batch"), batches)
        assertTrue(tracks.all { it.batchId.isEmpty() })
    }

    @Test
    fun changedServerDataOrItsSessionAndBatchRestartsWithTheLatestPayload() = runTest {
        val store = InMemoryOfflineWaveStore()
        val sessions = mutableListOf<String?>()
        val recommender = TinyMlOfflineRecommender(store, "42", onBatch = { session, _ -> sessions.add(session) })
        recommender.installProgram(program(sessionFromServerData = true))
        fun serverData(session: String) = session.encodeToByteArray().map { it.toInt() } + 0
        store.update("42") {
            it.copy(serverData = serverData("first"), serverDataSessionId = "session-1", serverDataBatchId = "batch-1")
        }
        assertEquals("501", recommender.next(tracks)?.id)
        assertEquals("first", sessions.last())

        store.update("42") { it.copy(serverData = serverData("second")) }
        assertEquals("501", recommender.next(tracks)?.id)
        assertEquals("second", sessions.last())
        assertEquals(serverData("second"), store.load("42").machineState.subList(START_DATA_COPY, START_DATA_COPY + 7))

        store.update("42") { it.copy(serverDataSessionId = "session-2") }
        assertEquals("501", recommender.next(tracks)?.id)
        store.update("42") { it.copy(serverDataBatchId = "batch-2") }
        assertEquals("501", recommender.next(tracks)?.id)
        assertEquals(listOf<String?>("first", "second", "second", "second"), sessions)
        val saved = store.load("42")
        assertEquals(4, saved.machineState[START_RUNS])
        assertEquals(1, saved.machineState[INIT_RUNS])
        assertEquals(0, saved.machineState[NEXT_RUNS])

        assertEquals("502", recommender.next(tracks)?.id)
        assertNull(sessions.last())
        assertEquals(4, store.load("42").machineState[START_RUNS])
        assertEquals(1, store.load("42").machineState[NEXT_RUNS])
    }

    @Test
    fun restoresOnlyRamBoundToTheExactProgramHashAndPrefix() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        recommender.next(tracks)
        val saved = store.load("42")

        TinyMlOfflineRecommender(store, "42").next(tracks)
        assertEquals(2, store.load("42").machineState[START_RUNS])
        assertEquals(1, store.load("42").machineState[INIT_RUNS])

        store.save("42", saved.copy(machineStateProgramHash = "different"))
        TinyMlOfflineRecommender(store, "42").next(tracks)
        assertEquals(1, store.load("42").machineState[START_RUNS])
        val corrupt = saved.machineState.toMutableList().also { it[0] = 0 }
        store.save("42", saved.copy(machineState = corrupt))
        TinyMlOfflineRecommender(store, "42").next(tracks)
        assertEquals(1, store.load("42").machineState[START_RUNS])
    }

    @Test
    fun changedCandidatesUpdateDownloadsWithoutRestartingThePair() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        recommender.next(tracks)
        val changed = tracks.dropLast(1) + Track(id = "506", title = "New download")

        assertEquals("502", recommender.next(changed)?.id)
        val saved = store.load("42")
        assertEquals(1, saved.machineState[START_RUNS])
        assertEquals(2, saved.machineState[DOWNLOAD_RUNS])
    }

    @Test
    fun replacementValidatesBeforePersistenceAndRestartsRuntime() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        recommender.next(tracks)
        val previous = store.load("42")
        assertFailsWith<IllegalArgumentException> { recommender.installProgram(listOf(1, 2, 3)) }
        assertEquals(previous, store.load("42"))

        recommender.installProgram(program(first = 504, second = 505))
        assertTrue(store.load("42").machineState.isEmpty())
        assertNull(store.load("42").appliedFeedbackEventId)
        assertNotEquals(previous.programHash, store.load("42").programHash)
        assertEquals("504", recommender.next(tracks)?.id)
        assertEquals(1, store.load("42").machineState[INIT_RUNS])
    }

    @Test
    fun failedRunAndRejectedOutputKeepRamAndFeedbackUnacknowledged() = runTest {
        for (words in listOf(program(next = 999), program(failNext = true))) {
            val store = InMemoryOfflineWaveStore()
            val recommender = TinyMlOfflineRecommender(store, "42")
            recommender.installProgram(words)
            recommender.next(tracks)
            store.update("42") { it.withFeedback(feedback("event")) }
            val saved = store.load("42")

            assertTrue(recommender.next(tracks) in tracks)
            assertEquals(saved.machineState, store.load("42").machineState)
            assertNull(store.load("42").appliedFeedbackEventId)
        }
    }

    @Test
    fun feedbackAppliesOnceAndPreservesLongToFloatDurationTransport() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        store.update("42") { state ->
            (0 until 260).fold(state) { current, index ->
                current.withFeedback(feedback("$index").copy(totalPlayedMs = 16_777_217L))
            }
        }
        recommender.next(tracks)
        assertNull(store.load("42").appliedFeedbackEventId)
        recommender.next(tracks)
        val saved = store.load("42")
        assertEquals("259", saved.appliedFeedbackEventId)
        assertEquals(256, saved.machineState[NEXT_ARGS + 6])
        assertEquals(4, saved.machineState[FEEDBACK_COPY])
        assertEquals((16_777_217L.toFloat() / 1000f).toRawBits(), saved.machineState[FEEDBACK_COPY + 768])

        recommender.next(tracks)
        assertEquals(0, store.load("42").machineState[NEXT_ARGS + 6])
        store.update("42") { it.withFeedback(feedback("new")) }
        recommender.next(tracks)
        assertEquals(1, store.load("42").machineState[NEXT_ARGS + 6])
        assertEquals("new", store.load("42").appliedFeedbackEventId)
    }

    @Test
    fun accountStateAndEligibleIdsRemainIsolated() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        assertEquals("501", recommender.next(tracks)?.id)
        assertEquals(OfflineWaveSnapshot(), store.load("43"))

        val other = TinyMlOfflineRecommender(store, "43")
        assertEquals("text-id", other.next(listOf(Track(id = "text-id", title = "Text")))?.id)
        assertTrue(recommender.next(tracks, setOf("502"))?.id != "502")
        assertFailsWith<IllegalArgumentException> { TinyMlOfflineRecommender(store, " " ) }
    }

    @Test
    fun atomicRamCommitPreservesFieldsWrittenWhileVmRuns() = runTest {
        val delegate = InMemoryOfflineWaveStore()
        val store = GatedLoadStore(delegate)
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        val next = async { recommender.next(tracks) }
        val baseline = store.baseline.await()
        assertTrue(baseline.feedback.isEmpty())
        assertTrue(baseline.machineState.isEmpty())
        delegate.update("42") {
            it.copy(settings = it.settings.copy(autoWaveEnabled = true)).withFeedback(feedback("concurrent"))
        }
        store.release.complete(Unit)

        assertEquals("501", next.await()?.id)
        val saved = delegate.load("42")
        assertTrue(saved.settings.autoWaveEnabled)
        assertEquals("concurrent", saved.feedback.single().eventId)
        assertEquals(1, saved.machineState[START_RUNS])
    }

    @Test
    fun concurrentRamReplacementPreventsStaleCommitAndFeedbackAcknowledgement() = runTest {
        val delegate = InMemoryOfflineWaveStore()
        val store = GatedLoadStore(delegate, gateAfterLoads = 1)
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        recommender.next(tracks)
        delegate.update("42") { it.withFeedback(feedback("pending")) }
        val next = async { recommender.next(tracks) }
        val baseline = store.baseline.await()
        val replacement = baseline.machineState.toMutableList().also { it[NEXT_RUNS] = 100 }
        delegate.update("42") { it.copy(machineState = replacement) }
        store.release.complete(Unit)

        assertTrue(next.await() in tracks)
        val saved = delegate.load("42")
        assertEquals(replacement, saved.machineState)
        assertNull(saved.appliedFeedbackEventId)
        assertEquals("pending", saved.feedback.single().eventId)
    }

    @Test
    fun concurrentServerDataUpdatePreventsStaleRamCommitAndFeedbackAcknowledgement() = runTest {
        val delegate = InMemoryOfflineWaveStore()
        val store = GatedLoadStore(delegate, gateAfterLoads = 1)
        val recommender = TinyMlOfflineRecommender(store, "42")
        recommender.installProgram(program())
        recommender.next(tracks)
        delegate.update("42") { it.withFeedback(feedback("pending")) }
        val next = async { recommender.next(tracks) }
        val baseline = store.baseline.await()
        delegate.update("42") {
            it.copy(serverData = listOf(77), serverDataSessionId = "updated-session", serverDataBatchId = "updated-batch")
        }
        store.release.complete(Unit)

        assertTrue(next.await() in tracks)
        val saved = delegate.load("42")
        assertEquals(baseline.machineState, saved.machineState)
        assertNull(saved.appliedFeedbackEventId)
        assertEquals(listOf(77), saved.serverData)
        assertEquals("updated-session", saved.serverDataSessionId)
        assertEquals("updated-batch", saved.serverDataBatchId)
        assertEquals("pending", saved.feedback.single().eventId)
    }

    private class GatedLoadStore(
        private val delegate: OfflineWaveStore,
        private val gateAfterLoads: Int = 0,
    ) : OfflineWaveStore by delegate {
        val baseline = CompletableDeferred<OfflineWaveSnapshot>()
        val release = CompletableDeferred<Unit>()
        private var loads = 0

        override suspend fun load(uid: String): OfflineWaveSnapshot {
            val snapshot = delegate.load(uid)
            if (loads++ == gateAfterLoads) {
                baseline.complete(snapshot)
                release.await()
            }
            return snapshot
        }
    }

    private fun feedback(id: String) = OfflineWaveFeedback(
        eventId = id, timestampSeconds = id.toLongOrNull() ?: 100, trackId = "501",
        type = OfflineWaveFeedbackType.Finished, playedSeconds = 3f,
    )

    private fun program(
        first: Int = 501, second: Int = 502, next: Int = 503, failNext: Boolean = false,
        startBatch: String = "", nextBatch: String = "",
        sessionFromServerData: Boolean = false,
    ): List<Int> {
        val code = mutableListOf<Int>()
        val entries = mutableListOf<Int>()
        fun write(address: Int, value: Int) { code.addAll(listOf(instruction(25, 0, 0), address, value)) }
        fun increment(address: Int) { code.addAll(listOf(instruction(1, 0, 1, 0), address, address, 1)) }
        fun entry(block: () -> Unit) {
            entries.add(RAM_SIZE + CODE_OFFSET + code.size)
            block()
            code.addAll(listOf(instruction(26, 0), 0))
        }
        entry { increment(INIT_RUNS) }
        entry {
            increment(START_RUNS)
            if (sessionFromServerData) {
                code.addAll(listOf(instruction(64, 0, 0, 4), START_DATA_COPY, IO, 2))
            }
            write(IO, first); write(IO + 1, second)
            write(IO + 2, if (sessionFromServerData) START_DATA_COPY else RAM_SIZE + STRING_OFFSET)
            write(IO + 3, RAM_SIZE + START_BATCH_OFFSET)
            write(IO + 4, 0)
        }
        entry {
            increment(NEXT_RUNS)
            code.addAll(listOf(instruction(64, 0, 3, 0), NEXT_ARGS, 1, 7))
            code.addAll(listOf(instruction(64, 0, 0, 0), FEEDBACK_COPY, IO, 1024))
            write(IO, next); write(IO + 1, RAM_SIZE + NEXT_BATCH_OFFSET); write(IO + 2, 0)
            if (failNext) code.add(instruction(0))
        }
        entry { increment(DOWNLOAD_RUNS) }
        val words = IntArray(CODE_OFFSET + code.size)
        words[0] = 0x54455336; words[8] = RAM_SIZE; words[9] = 1800; words[10] = 1801
        words[11] = IO; words[12] = 1024; words[13] = 3900
        words[14] = RAM_SIZE + CODE_OFFSET; words[15] = RAM_SIZE + words.size
        words[16] = 1802; words[17] = 63; words[18] = 4; words[62] = RAM_SIZE - 1
        entries.forEachIndexed { index, address -> words[63 + index] = address }
        startBatch.encodeToByteArray().forEachIndexed { index, byte -> words[START_BATCH_OFFSET + index] = byte.toInt() }
        nextBatch.encodeToByteArray().forEachIndexed { index, byte -> words[NEXT_BATCH_OFFSET + index] = byte.toInt() }
        code.toIntArray().copyInto(words, CODE_OFFSET)
        return words.toList()
    }

    private companion object {
        const val RAM_SIZE = 4096
        const val CODE_OFFSET = 128
        const val STRING_OFFSET = 72
        const val START_BATCH_OFFSET = 80
        const val NEXT_BATCH_OFFSET = 104
        const val IO = 128
        const val INIT_RUNS = 1900
        const val START_RUNS = 1901
        const val NEXT_RUNS = 1902
        const val DOWNLOAD_RUNS = 1903
        const val NEXT_ARGS = 1910
        const val FEEDBACK_COPY = 2000
        const val START_DATA_COPY = 3100
    }
}
