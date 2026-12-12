package com.yawave.app.offline

import com.yawave.app.network.model.Track
import kotlin.random.Random

interface OfflineWaveRecommender {
    suspend fun next(candidates: List<Track>, excludedIds: Set<String> = emptySet()): Track?
}

/** Download-only fallback until the original TinyML program and VM can be verified. */
class ShuffleOfflineRecommender(
    private val store: OfflineWaveStore,
    private val uid: String,
    private val random: Random = Random.Default,
) : OfflineWaveRecommender {
    init { require(uid.isNotBlank()) { "Offline wave requires a known account UID" } }

    override suspend fun next(candidates: List<Track>, excludedIds: Set<String>): Track? {
        val byId = candidates.asSequence()
            .filter { it.id.isNotBlank() && it.id !in excludedIds }
            .distinctBy { it.id }
            .associateBy { it.id }
        var selected: Track? = null
        store.update(uid) { snapshot ->
            if (byId.isEmpty()) return@update snapshot.copy(shuffle = OfflineWaveShuffleState())
            val old = snapshot.shuffle
            val known = old.candidateIds.toSet()
            val remaining = old.remainingIds.filter { it in byId }.distinct().toMutableList()
            remaining.addAll((byId.keys - known).shuffled(random))
            if (remaining.isEmpty()) remaining.addAll(byId.keys.shuffled(random))
            if (byId.size > 1 && remaining.first() == old.lastTrackId) {
                val otherIndex = remaining.indexOfFirst { it != old.lastTrackId }
                if (otherIndex >= 0) {
                    val first = remaining[0]
                    remaining[0] = remaining[otherIndex]
                    remaining[otherIndex] = first
                } else {
                    // A changed catalog may leave only the previously played track in the bag.
                    remaining.add(0, byId.keys.filter { it != old.lastTrackId }.random(random))
                }
            }
            val id = remaining.removeAt(0)
            selected = byId.getValue(id)
            snapshot.copy(shuffle = OfflineWaveShuffleState(remaining, byId.keys.toList(), id))
        }
        return selected
    }
}
