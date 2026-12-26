package com.yawave.app.offline.reactions

import com.yawave.app.network.FckCensorService
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.dislike
import com.yawave.app.network.like
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PersistedTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val PERMANENT_TRACK_HTTP_CODE = Regex("""HTTP\s+(400|404|422)\b""")

internal fun isPermanentTrackRejection(error: Throwable): Boolean {
    val msg = error.message ?: return false
    return PERMANENT_TRACK_HTTP_CODE.containsMatchIn(msg)
}

@Serializable
data class PendingTrackReaction(
    val trackId: String,
    val trackFullId: String,
    val liked: Boolean,
    val disliked: Boolean,
    val revision: Long,
    val track: PersistedTrack? = null,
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
    val localLikedTracks: Map<String, PersistedTrack> = emptyMap(),
    val localPlaylistTracks: Map<String, List<PersistedTrack>> = emptyMap(),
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
        track: Track? = null,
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
        if (liked && track != null && FckCensorService.isVirtualTrack(trackId)) {
            val persisted = PersistedTrack.fromTrack(track)
            return@withLock save(
                previous.copy(
                    pending = previous.pending - trackId,
                    acknowledged = previous.acknowledged - trackId,
                    localLikedTracks = previous.localLikedTracks + (trackId to persisted),
                    revision = revision,
                    hasTrackSnapshot = true,
                ).overlay(previous.likedIds, previous.dislikedIds),
            )
        }
        val nextLocalLikes = if (!liked) previous.localLikedTracks - trackId else previous.localLikedTracks
        val action = PendingTrackReaction(
            trackId = trackId,
            trackFullId = trackFullId,
            liked = liked,
            disliked = disliked,
            revision = revision,
            track = track?.let(PersistedTrack::fromTrack),
        )
        save(
            previous.copy(
                pending = previous.pending + (trackId to action),
                acknowledged = previous.acknowledged - trackId,
                localLikedTracks = nextLocalLikes,
                revision = revision,
                hasTrackSnapshot = true,
            ).overlay(previous.likedIds, previous.dislikedIds),
        )
    }

    suspend fun localLikedTracks(): List<Track> = mutex.withLock {
        load().localLikedTracks.values.mapNotNull { it.toTrack() }
    }

    suspend fun localPlaylistTracks(playlistKey: String): List<Track> = mutex.withLock {
        load().localPlaylistTracks[playlistKey].orEmpty().mapNotNull { it.toTrack() }
    }

    suspend fun addLocalPlaylistTracks(
        playlistKey: String,
        tracks: List<Track>,
        addToEnd: Boolean,
    ): OfflineReactionSnapshot = mutex.withLock {
        val previous = load()
        if (tracks.isEmpty()) return@withLock previous
        val existing = previous.localPlaylistTracks[playlistKey].orEmpty()
        val existingIds = existing.mapTo(HashSet()) { it.id }
        val additions = tracks
            .filter { it.id.isNotBlank() && existingIds.add(it.id) }
            .map(PersistedTrack::fromTrack)
        if (additions.isEmpty()) return@withLock previous
        val merged = if (addToEnd) existing + additions else additions + existing
        save(
            previous.copy(
                localPlaylistTracks = previous.localPlaylistTracks + (playlistKey to merged),
            ),
        )
    }

    suspend fun removeLocalPlaylistTrack(
        playlistKey: String,
        trackId: String,
    ): OfflineReactionSnapshot = mutex.withLock {
        val previous = load()
        val existing = previous.localPlaylistTracks[playlistKey] ?: return@withLock previous
        val filtered = existing.filterNot { it.id == trackId }
        val nextMap = if (filtered.isEmpty()) {
            previous.localPlaylistTracks - playlistKey
        } else {
            previous.localPlaylistTracks + (playlistKey to filtered)
        }
        save(previous.copy(localPlaylistTracks = nextMap))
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
            if (actions.isEmpty()) return@withLock Result.success(Unit)
            val acknowledged = mutableListOf<PendingTrackReaction>()
            val permanentlyRejected = mutableListOf<PendingTrackReaction>()
            try {
                for (action in actions) {
                    try {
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
                        acknowledged += action
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (!isPermanentTrackRejection(error)) throw error
                        permanentlyRejected += action
                    }
                }
            } finally {
                if (acknowledged.isNotEmpty() || permanentlyRejected.isNotEmpty()) {
                    withContext(NonCancellable) {
                        mutex.withLock {
                            val latest = load()
                            var nextPending = latest.pending
                            var nextAcknowledged = latest.acknowledged
                            var nextLocalLikes = latest.localLikedTracks
                            var changed = false
                            var needsOverlay = false
                            for (action in acknowledged) {
                                if (nextPending[action.trackId]?.revision == action.revision) {
                                    nextPending = nextPending - action.trackId
                                    nextAcknowledged = nextAcknowledged + (action.trackId to action)
                                    changed = true
                                }
                            }
                            for (action in permanentlyRejected) {
                                if (nextPending[action.trackId]?.revision == action.revision) {
                                    nextPending = nextPending - action.trackId
                                    nextLocalLikes = when {
                                        action.liked && action.track != null ->
                                            nextLocalLikes + (action.trackId to action.track)
                                        !action.liked ->
                                            nextLocalLikes - action.trackId
                                        else ->
                                            nextLocalLikes
                                    }
                                    changed = true
                                    needsOverlay = true
                                }
                            }
                            if (changed) {
                                val updated = latest.copy(
                                    pending = nextPending,
                                    acknowledged = nextAcknowledged,
                                    localLikedTracks = nextLocalLikes,
                                )
                                save(if (needsOverlay) updated.overlay(latest.likedIds, latest.dislikedIds) else updated)
                            }
                        }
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
    val likes = (serverLikedIds + localLikedTracks.keys).toMutableSet()
    val dislikes = serverDislikedIds.toMutableSet()
    for (action in (acknowledged + pending).values) {
        if (action.liked) likes.add(action.trackId) else likes.remove(action.trackId)
        if (action.disliked) dislikes.add(action.trackId) else dislikes.remove(action.trackId)
    }
    return copy(likedIds = likes, dislikedIds = dislikes)
}
