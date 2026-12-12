package com.yawave.app.offline

import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.model.Track
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class ShuffleOfflineRecommenderTest {
    private val tracks = (1..4).map { Track(id = it.toString(), title = "Track $it") }

    @Test
    fun usesEveryCandidateOnceAndAvoidsImmediateRepeatAcrossCycles() = runTest {
        val recommender = ShuffleOfflineRecommender(InMemoryOfflineWaveStore(), "42", Random(7))
        val firstCycle = List(4) { recommender.next(tracks)!!.id }
        val secondCycle = List(4) { recommender.next(tracks)!!.id }

        assertEquals(tracks.map { it.id }.toSet(), firstCycle.toSet())
        assertEquals(tracks.map { it.id }.toSet(), secondCycle.toSet())
        assertNotEquals(firstCycle.last(), secondCycle.first())
    }

    @Test
    fun restartContinuesSavedBagAndKeepsOtherAccountIndependent() = runTest {
        val store = InMemoryOfflineWaveStore()
        val original = ShuffleOfflineRecommender(store, "42", Random(1))
        val first = original.next(tracks)!!.id
        val remaining = store.load("42").shuffle.remainingIds
        val restored = ShuffleOfflineRecommender(store, "42", Random(999))

        assertEquals(remaining.first(), restored.next(tracks)!!.id)
        assertNotEquals(first, store.load("42").shuffle.lastTrackId)
        assertEquals(OfflineWaveSnapshot(), store.load("43"))
    }

    @Test
    fun excludesRemovedAndDislikedTracksAndAcceptsNewDownloads() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = ShuffleOfflineRecommender(store, "42", Random(9))
        recommender.next(tracks)
        val changed = listOf(tracks[0], Track(id = "5", title = "New download"))

        repeat(8) { assertEquals("5", recommender.next(changed, setOf("1"))!!.id) }
        assertEquals(setOf("5"), store.load("42").shuffle.candidateIds.toSet())
    }

    @Test
    fun oneCandidateRepeatsAndEmptyPoolClearsBag() = runTest {
        val store = InMemoryOfflineWaveStore()
        val recommender = ShuffleOfflineRecommender(store, "42", Random(3))
        repeat(3) { assertEquals(tracks.first(), recommender.next(listOf(tracks.first()))) }
        assertNull(recommender.next(emptyList()))
        assertEquals(emptyList(), store.load("42").shuffle.remainingIds)
        assertNull(store.load("42").shuffle.lastTrackId)
    }

    @Test
    fun shuffleDoesNotOverwriteSettingsOwnershipOrFeedback() = runTest {
        val store = InMemoryOfflineWaveStore()
        val feedback = OfflineWaveFeedback("event-1", 100L, "1", OfflineWaveFeedbackType.Started)
        val snapshot = OfflineWaveSnapshot(
            settings = OfflineWaveSettings(autoWaveEnabled = true),
            ownership = mapOf("1" to setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave)),
            feedback = listOf(feedback),
        )
        store.save("42", snapshot)
        ShuffleOfflineRecommender(store, "42", Random(1)).next(tracks)

        assertEquals(snapshot.settings, store.load("42").settings)
        assertEquals(snapshot.ownership, store.load("42").ownership)
        assertEquals(snapshot.feedback, store.load("42").feedback)
    }

    @Test
    fun rejectsUnknownAccountAndBoundsFeedbackHistory() = runTest {
        val store = InMemoryOfflineWaveStore()
        assertFailsWith<IllegalArgumentException> { store.load("") }
        assertFailsWith<IllegalArgumentException> { ShuffleOfflineRecommender(store, " ") }
        var snapshot = OfflineWaveSnapshot()
        repeat(300) { index ->
            snapshot = snapshot.withFeedback(OfflineWaveFeedback("$index", index.toLong(), "1", OfflineWaveFeedbackType.Finished, 4f))
        }
        assertEquals(256, snapshot.feedback.size)
        assertEquals("44", snapshot.feedback.first().eventId)
        assertEquals(listOf(2, 3, 4, 5, 6, 7, 8), OfflineWaveFeedbackType.entries.map { it.wireCode })
    }
}
