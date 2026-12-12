package com.yawave.app.offline.reactions

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.dislike
import com.yawave.app.network.like
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PendingTrackReaction(
    val trackId: String,
    val trackFullId: String,
    val liked: Boolean,
    val disliked: Boolean,
    val revision: Long,
)

@Serializable
data class OfflineReactionSnapshot(
    val likedIds: Set<String> = emptySet(),
    val dislikedIds: Set<String> = emptySet(),
    val dislikedArtistIds: Set<String> = emptySet(),
    val hasTrackSnapshot: Boolean = false,
    val pending: Map<String, PendingTrackReaction> = emptyMap(),
    val acknowledged: Map<String, PendingTrackReaction> = emptyMap(),
    val revision: Long = 0L,
)

interface OfflineReactionStorage {
    suspend fun load(uid: String): OfflineReactionSnapshot
    suspend fun save(uid: String, snapshot: OfflineReactionSnapshot)
}

class InMemoryOfflineReactionStorage : OfflineReactionStorage {
    private val snapshots = mutableMapOf<String, OfflineReactionSnapshot>()
    override suspend fun load(uid: String): OfflineReactionSnapshot = snapshots[uid] ?: OfflineReactionSnapshot()
    override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) { snapshots[uid] = snapshot }
}

internal object OfflineReactionCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(snapshot: OfflineReactionSnapshot): String = json.encodeToString(OfflineReactionSnapshot.serializer(), snapshot)
    fun decode(raw: String): OfflineReactionSnapshot = json.decodeFromString(OfflineReactionSnapshot.serializer(), raw)
    fun accountKey(uid: String): String {
        require(uid.isNotBlank())
        return uid.encodeToByteArray().joinToString("") { byte ->
            (byte.toInt() and 255).toString(16).padStart(2, '0')
        }
    }
}

expect fun createOfflineReactionStorage(): OfflineReactionStorage

/** Account-local desired reactions; network failures leave the latest intent in the outbox. */
class OfflineReactions(
    private val storage: OfflineReactionStorage,
    private val uid: String,
) {
    private val mutex = Mutex()
    private val syncMutex = Mutex()
    private var current: OfflineReactionSnapshot? = null

    init { require(uid.isNotBlank()) }

    private suspend fun load(): OfflineReactionSnapshot = current ?: storage.load(uid).also { current = it }

    private suspend fun save(snapshot: OfflineReactionSnapshot): OfflineReactionSnapshot {
        storage.save(uid, snapshot)
        current = snapshot
        return snapshot
    }

    suspend fun snapshot(): OfflineReactionSnapshot = mutex.withLock { load() }

    suspend fun record(
        trackId: String,
        trackFullId: String,
        liked: Boolean,
        disliked: Boolean,
        baseLikedIds: Set<String>,
        baseDislikedIds: Set<String>,
    ): OfflineReactionSnapshot = mutex.withLock {
        require(trackId.isNotBlank() && trackFullId.isNotBlank())
        require(!liked || !disliked)
        val stored = load()
        val previous = if (stored.hasTrackSnapshot || stored.likedIds.isNotEmpty() || stored.dislikedIds.isNotEmpty()) {
            stored
        } else {
            stored.overlay(baseLikedIds, baseDislikedIds)
        }
        val revision = previous.revision + 1L
        val action = PendingTrackReaction(trackId, trackFullId, liked, disliked, revision)
        save(previous.copy(
            pending = previous.pending + (trackId to action),
            acknowledged = previous.acknowledged - trackId,
            revision = revision,
            hasTrackSnapshot = true,
        ).overlay(previous.likedIds, previous.dislikedIds))
    }

    /** A nullable server set means that side has not been fetched successfully. */
    suspend fun merge(
        serverLikedIds: Set<String>? = null,
        serverDislikedIds: Set<String>? = null,
        serverDislikedArtistIds: Set<String>? = null,
    ): OfflineReactionSnapshot = mutex.withLock {
        val previous = load()
        val confirmed = if (serverLikedIds != null && serverDislikedIds != null) {
            previous.acknowledged.filterValues { action ->
                action.liked == (action.trackId in serverLikedIds) &&
                    action.disliked == (action.trackId in serverDislikedIds)
            }.keys
        } else emptySet()
        save(previous.copy(
            acknowledged = previous.acknowledged - confirmed,
            dislikedArtistIds = serverDislikedArtistIds ?: previous.dislikedArtistIds,
            hasTrackSnapshot = previous.hasTrackSnapshot || serverLikedIds != null || serverDislikedIds != null,
        ).overlay(
            serverLikedIds ?: previous.likedIds,
            serverDislikedIds ?: previous.dislikedIds,
        ))
    }

    /** Upload a finite snapshot; a newer edit stays pending for the next call. */
    suspend fun sync(api: YaMusicApi): Result<Unit> = syncMutex.withLock {
        try {
            val actions = mutex.withLock { load().pending.values.toList() }
            for (action in actions) {
                if (action.liked) {
                    api.dislike(uid, action.trackFullId, remove = true).getOrThrow()
                    api.like(uid, action.trackFullId, remove = false).getOrThrow()
                } else if (action.disliked) {
                    api.like(uid, action.trackFullId, remove = true).getOrThrow()
                    api.dislike(uid, action.trackFullId, remove = false).getOrThrow()
                } else {
                    api.like(uid, action.trackFullId, remove = true).getOrThrow()
                    api.dislike(uid, action.trackFullId, remove = true).getOrThrow()
                }
                mutex.withLock {
                    val latest = load()
                    if (latest.pending[action.trackId]?.revision == action.revision) {
                        save(latest.copy(
                            pending = latest.pending - action.trackId,
                            acknowledged = latest.acknowledged + (action.trackId to action),
                        ))
                    }
                }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}

private fun OfflineReactionSnapshot.overlay(
    serverLikedIds: Set<String>,
    serverDislikedIds: Set<String>,
): OfflineReactionSnapshot {
    val likes = serverLikedIds.toMutableSet()
    val dislikes = serverDislikedIds.toMutableSet()
    for (action in (acknowledged + pending).values) {
        if (action.liked) likes.add(action.trackId) else likes.remove(action.trackId)
        if (action.disliked) dislikes.add(action.trackId) else dislikes.remove(action.trackId)
    }
    return copy(likedIds = likes, dislikedIds = dislikes)
}
