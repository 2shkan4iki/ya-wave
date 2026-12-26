package com.yawave.app.network.ynison

import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlinx.coroutines.CancellationException

class YnisonTrackResolver(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val cacheLock = SyncReLock()
    private val cache = LinkedHashMap<String, Track>()

    fun placeholderTrack(
        playable: YnisonTrackPlayable,
        fallbackMeta: YnisonFallbackMeta?,
        durationMs: Long = 0L,
    ): Track = Track(
        id = playable.track.id,
        albumId = playable.track.albumId,
        title = fallbackMeta?.title?.takeIf { it.isNotBlank() } ?: playable.track.id,
        durationMs = durationMs.coerceAtLeast(0L),
        cover = fallbackMeta?.coverUrl,
        batchId = playable.batchId.orEmpty(),
    )

    fun getCached(trackId: String): Track? = cacheLock.withLock {
        val existing = cache.remove(trackId) ?: return@withLock null
        cache[trackId] = existing
        existing
    }

    fun cacheTracks(tracks: Collection<Track>) {
        if (tracks.isEmpty()) return
        cacheLock.withLock {
            for (track in tracks) {
                if (track.id.isBlank()) continue
                cache.remove(track.id)
                cache[track.id] = track
            }
            while (cache.size > maxEntries) {
                val eldestKey = cache.entries.firstOrNull()?.key ?: break
                cache.remove(eldestKey)
            }
        }
    }

    fun clearCache() {
        cacheLock.withLock {
            cache.clear()
        }
    }

    suspend fun resolveTracks(
        playables: List<YnisonTrackPlayable>,
        currentIndex: Int,
        localQueue: List<Track> = emptyList(),
        offlineLookup: suspend (List<String>) -> Map<String, Track> = { emptyMap() },
        fetchBatch: suspend (List<String>) -> List<Track> = { emptyList() },
        safeMode: Boolean = false,
        fallbackMeta: YnisonFallbackMeta? = null,
        currentDurationMs: Long = 0L,
    ): List<Track> {
        if (playables.isEmpty()) return emptyList()

        val safeCurrent = currentIndex.coerceIn(0, playables.lastIndex)
        val localByFullId = HashMap<String, Track>(localQueue.size)
        val localById = HashMap<String, Track>(localQueue.size)
        for (track in localQueue) {
            localByFullId[track.fullId()] = track
            if (!localById.containsKey(track.id)) {
                localById[track.id] = track
            }
        }

        val resolved = arrayOfNulls<Track>(playables.size)
        for (i in playables.indices) {
            val playable = playables[i]
            val fullId = if (playable.track.albumId != null) {
                "${playable.track.id}:${playable.track.albumId}"
            } else {
                playable.track.id
            }
            val found = localByFullId[fullId]
                ?: localById[playable.track.id]
                ?: getCached(playable.track.id)
            if (found != null) {
                resolved[i] = found
            }
        }

        val hydrateRange = if (safeMode) {
            val start = (safeCurrent - SAFE_MODE_WINDOW_BEFORE).coerceAtLeast(0)
            val end = (safeCurrent + SAFE_MODE_WINDOW_AFTER).coerceAtMost(playables.lastIndex)
            start..end
        } else {
            playables.indices
        }

        val missingForOffline = LinkedHashSet<String>()
        for (i in hydrateRange) {
            if (resolved[i] == null) {
                missingForOffline.add(playables[i].track.id)
            }
        }

        if (missingForOffline.isNotEmpty()) {
            val offlineFound = try {
                offlineLookup(missingForOffline.toList())
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyMap()
            }
            if (offlineFound.isNotEmpty()) {
                cacheTracks(offlineFound.values)
                for (i in hydrateRange) {
                    if (resolved[i] == null) {
                        val track = offlineFound[playables[i].track.id]
                        if (track != null) {
                            resolved[i] = track
                        }
                    }
                }
            }
        }

        val missingForNetwork = LinkedHashSet<String>()
        for (i in hydrateRange) {
            if (resolved[i] == null) {
                missingForNetwork.add(playables[i].track.id)
            }
        }

        if (missingForNetwork.isNotEmpty()) {
            val fetchedMap = HashMap<String, Track>(missingForNetwork.size)
            for (chunk in missingForNetwork.chunked(FETCH_BATCH_SIZE)) {
                val batch = try {
                    fetchBatch(chunk)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                if (batch.isNotEmpty()) {
                    cacheTracks(batch)
                    for (track in batch) {
                        fetchedMap[track.id] = track
                    }
                }
            }
            if (fetchedMap.isNotEmpty()) {
                for (i in hydrateRange) {
                    if (resolved[i] == null) {
                        val track = fetchedMap[playables[i].track.id]
                        if (track != null) {
                            resolved[i] = track
                        }
                    }
                }
            }
        }

        return List(playables.size) { i ->
            val playable = playables[i]
            val base = resolved[i] ?: placeholderTrack(
                playable = playable,
                fallbackMeta = if (i == safeCurrent) fallbackMeta else null,
                durationMs = if (i == safeCurrent) currentDurationMs else 0L,
            )
            applyPlayableMetadata(base, playable)
        }
    }

    private fun applyPlayableMetadata(track: Track, playable: YnisonTrackPlayable): Track {
        val targetBatchId = playable.batchId?.takeIf { it.isNotBlank() } ?: track.batchId
        val targetAlbumId = track.albumId ?: playable.track.albumId
        return if (targetBatchId != track.batchId || targetAlbumId != track.albumId) {
            track.copy(batchId = targetBatchId, albumId = targetAlbumId)
        } else {
            track
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1_000
        const val FETCH_BATCH_SIZE = 100
        const val SAFE_MODE_WINDOW_BEFORE = 5
        const val SAFE_MODE_WINDOW_AFTER = 25
    }
}
