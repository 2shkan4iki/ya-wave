package com.yawave.app.ui.state

import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.offline.TinyMlOfflineRecommender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The local source never changes the API's global network policy. */
internal class OfflineWaveController(private val store: AppStore) {
    private companion object {
        const val MAX_FAILED_FILES = 4096
        const val MAX_CONSECUTIVE_FAILURES = 10
    }

    private data class FailedFileMarker(val path: String?, val savedAtMs: Long?)
    private var recommender: TinyMlOfflineRecommender? = null
    private var recommenderUid = ""
    private var recommenderGeneration = -1L

    private fun recommender(uid: String, generation: Long): TinyMlOfflineRecommender {
        if (recommenderUid != uid || recommenderGeneration != generation) {
            if (recommenderUid != uid) failedFiles.clear()
            recommenderUid = uid
            recommenderGeneration = generation
            recommender = TinyMlOfflineRecommender(
                store.offlineWaveStorage, uid,
                onBatch = { sessionId, _ ->
                    if (isCurrent(uid, generation) && store._state.value.wave.playbackMode == WavePlaybackMode.Offline && sessionId != null) {
                        store.activeWaveSessionId = sessionId
                        store._state.update { it.copy(wave = it.wave.copy(sessionId = sessionId)) }
                    }
                },
                executionDispatcher = store.offlineWaveDispatcher,
            )
        }
        return requireNotNull(recommender)
    }

    private fun isCurrent(uid: String, generation: Long) =
        store._state.value.uid == uid && store.waveGeneration == generation
    private val failedFiles = LinkedHashMap<String, FailedFileMarker>()
    private var pendingAdvancePauseGeneration = 0L
    private var consecutiveFailureCount = 0

    fun resetConsecutiveFailures() {
        consecutiveFailureCount = 0
    }

    private fun recordFailedFile(trackId: String, marker: FailedFileMarker) {
        failedFiles.remove(trackId)
        while (failedFiles.size >= MAX_FAILED_FILES) {
            val oldestKey = failedFiles.keys.firstOrNull() ?: break
            failedFiles.remove(oldestKey)
        }
        failedFiles[trackId] = marker
    }

    fun clearFailedTrack(trackId: String) {
        failedFiles.remove(trackId)
    }

    private suspend fun candidates(): List<Track> {
        val state = store._state.value
        val uid = state.uid
        val failedSnapshot = failedFiles.toMap()
        val (rawTracks, activePaths, savedAtById) = withContext(store.ioDispatcher) {
            val metas = OfflineMusicStore.loadIndex(uid)
            val savedMap = metas.associate { it.id to it.savedAtMs }
            val custom = store.offlineWaveCandidates?.invoke()
            val tracks = custom ?: metas.mapNotNull { meta ->
                if (OfflineMusicStore.localFilePath(meta.id, uid) != null) meta.toTrack() else null
            }
            val paths = HashMap<String, String?>(failedSnapshot.size)
            for (track in tracks) {
                if (track.id in failedSnapshot) {
                    paths[track.id] = OfflineMusicStore.localFilePath(track.id, uid)
                }
            }
            Triple(tracks, paths, savedMap)
        }
        val staleFailedIds = mutableListOf<String>()
        val result = rawTracks.asSequence()
            .filter { track ->
                val marker = failedSnapshot[track.id]
                val isFailed = if (marker != null) {
                    val currentPath = activePaths[track.id]
                    val currentSavedAt = savedAtById[track.id]
                    val matchesSavedAt = marker.savedAtMs == null || marker.savedAtMs == currentSavedAt
                    if (marker.path == currentPath && matchesSavedAt) {
                        true
                    } else {
                        staleFailedIds += track.id
                        false
                    }
                } else {
                    false
                }
                !isFailed && !track.isNonMusic() &&
                    track.id !in state.dislikedTrackIds &&
                    (state.allowExplicit || !track.explicit) &&
                    track.allArtists().none { it.id in state.dislikedArtistIds }
            }.toList()
        staleFailedIds.forEach { failedFiles.remove(it) }
        return result
    }

    fun canPlay(trackId: String): Boolean {
        val state = store._state.value
        val tracks = store.offlineWaveCandidates?.invoke() ?: state.downloadedTracks
        val track = tracks.firstOrNull { it.id == trackId } ?: return false
        val marker = failedFiles[trackId]
        if (marker != null) {
            val currentSavedAt = state.downloadedTrackMetas.firstOrNull { it.id == trackId }?.savedAtMs
            if (currentSavedAt != null && marker.savedAtMs != null && currentSavedAt != marker.savedAtMs) {
                failedFiles.remove(trackId)
            } else {
                return false
            }
        }
        return !track.isNonMusic() &&
            track.id !in state.dislikedTrackIds &&
            (state.allowExplicit || !track.explicit) &&
            track.allArtists().none { it.id in state.dislikedArtistIds }
    }

    private fun isAllowedByState(track: Track, state: AppUiState): Boolean =
        !track.isNonMusic() &&
            track.id !in failedFiles &&
            track.id !in state.dislikedTrackIds &&
            (state.allowExplicit || !track.explicit) &&
            track.allArtists().none { it.id in state.dislikedArtistIds }

    private suspend fun nextCandidate(uid: String, generation: Long, excludedId: String? = null): Pair<Track?, Int> {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isCurrent(uid, generation)) throw CancellationException("Offline wave session changed")
            val pool = candidates()
            val next = recommender(uid, generation).next(pool, if (pool.size > 1) setOfNotNull(excludedId) else emptySet())
            if (!isCurrent(uid, generation)) throw CancellationException("Offline wave session changed")
            if (next == null) {
                return null to 0
            }
            val latestState = store._state.value
            val available = pool.firstOrNull { it.id == next.id && isAllowedByState(it, latestState) }
            if (available != null) {
                val remainingCount = pool.count { isAllowedByState(it, latestState) }
                return available.copy(batchId = next.batchId) to remainingCount
            }
        }
    }

    fun replaceTailAndAdvance() {
        val player = store._state.value.player
        store._state.update { it.copy(player = it.player.copy(queue = player.queue.take(player.index + 1))) }
        store.recomputeActiveDjPlan()
        store.scheduleNextTrackAnalysisIfNeeded()
        store.syncHostQueueToRoom()
        refill(advance = true)
    }

    fun start(station: String, keepCurrent: Boolean = false, advance: Boolean = false) {
        if (station != WAVE || store._state.value.uid.isBlank()) {
            val error = if (station != WAVE) store.strings.offlineWavePersonalOnly else store.strings.authRequired
            store._state.update { it.copy(wave = it.wave.copy(loading = false, error = error)) }
            store.showToast(error)
            return
        }
        store.wavePlayJob?.cancel()
        store.waveMoreJob?.cancel()
        if (!keepCurrent) {
            consecutiveFailureCount = 0
        }
        val generation = ++store.waveGeneration
        val uid = store._state.value.uid
        val pauseGeneration = store.playbackPauseGeneration
        store.activeWaveStation = WAVE
        store.activeWaveSessionId = ""
        store.pendingWaveFeedbacks.clear()
        store.pendingWaveAdvance = false
        store._state.update { it.copy(wave = it.wave.copy(
            playbackMode = WavePlaybackMode.Offline, activeStation = WAVE, sessionId = "",
            loading = true, error = null,
        )) }
        store.wavePlayJob = store.scope.launch {
            try {
                val current = store._state.value.player.currentTrack
                val (chosen, candidateCount) = nextCandidate(uid, generation, current?.id.takeIf { keepCurrent })
                if (!isCurrent(uid, generation)) return@launch
                store._state.update { it.copy(wave = it.wave.copy(offlineCandidateCount = candidateCount, loading = false)) }
                if (chosen == null) {
                    store._state.update { it.copy(
                        wave = it.wave.copy(error = store.strings.offlineWaveEmpty),
                        player = if (keepCurrent && !advance) it.player else it.player.copy(isPlaying = false),
                    ) }
                    if (!keepCurrent || advance) {
                        store.showToast(store.strings.offlineWaveEmpty)
                        store.stopUnavailablePlayback()
                    }
                    return@launch
                }
                if (keepCurrent && current != null && store._state.value.player.isWaveQueue) {
                    val p = store._state.value.player
                    val queue = p.queue.take(p.index + 1) + chosen
                    store._state.update { it.copy(player = it.player.copy(queue = queue), wave = it.wave.copy(tracks = queue)) }
                    store.recomputeActiveDjPlan()
                    store.scheduleNextTrackAnalysisIfNeeded()
                    store.syncHostQueueToRoom()
                    if (advance && pauseGeneration == store.playbackPauseGeneration) store.selectQueueIndex(p.index + 1)
                } else {
                    store._state.update { it.copy(wave = it.wave.copy(tracks = listOf(chosen))) }
                    store.playQueueInternal(listOf(chosen), sourceTitle = store.strings.myWave,
                        sourceHeader = store.strings.offlineWave, sourceTarget = "station:$WAVE", isWave = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrent(uid, generation)) store._state.update { it.copy(
                    wave = it.wave.copy(loading = false, error = error.message ?: store.strings.waveStartFailed),
                ) }
                if (isCurrent(uid, generation) && (!keepCurrent || advance)) {
                    store._state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    store.stopUnavailablePlayback()
                }
            }
        }
    }

    fun refill(advance: Boolean) {
        val p = store._state.value.player
        if (!p.isWaveQueue) return
        if (advance) {
            store.pendingWaveAdvance = true
            pendingAdvancePauseGeneration = store.playbackPauseGeneration
        }
        if (store.waveMoreJob?.isActive == true) return
        if (!advance && p.queue.lastIndex - p.index >= 1) return
        val generation = store.waveGeneration
        val uid = store._state.value.uid
        store.waveMoreJob = store.scope.launch {
            try {
                val (next, candidateCount) = nextCandidate(uid, generation)
                if (!isCurrent(uid, generation)) return@launch
                val current = store._state.value.player
                if (next == null) {
                    val shouldStop = store.pendingWaveAdvance
                    store.pendingWaveAdvance = false
                    store._state.update { it.copy(
                        wave = it.wave.copy(error = store.strings.offlineWaveEmpty, offlineCandidateCount = 0),
                        player = if (shouldStop) it.player.copy(isPlaying = false) else it.player,
                    ) }
                    if (shouldStop) store.stopUnavailablePlayback()
                    return@launch
                }
                val newIndex = current.queue.size
                store._state.update { it.copy(
                    player = it.player.copy(queue = it.player.queue + next),
                    wave = it.wave.copy(tracks = it.wave.tracks + next, offlineCandidateCount = candidateCount, error = null),
                ) }
                store.recomputeActiveDjPlan()
                store.scheduleNextTrackAnalysisIfNeeded()
                store.syncHostQueueToRoom()
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    if (pendingAdvancePauseGeneration == store.playbackPauseGeneration) store.selectQueueIndex(newIndex)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val shouldStop = store.pendingWaveAdvance
                if (isCurrent(uid, generation)) store._state.update { it.copy(
                    wave = it.wave.copy(loading = false, error = error.message ?: store.strings.waveNextLoadFailed),
                    player = if (shouldStop) it.player.copy(isPlaying = false) else it.player,
                ) }
                if (isCurrent(uid, generation) && shouldStop) store.stopUnavailablePlayback()
            } finally {
                if (isCurrent(uid, generation)) store.pendingWaveAdvance = false
            }
        }
    }

    fun failed(trackId: String) {
        val state = store._state.value
        val savedAtMs = state.downloadedTrackMetas.firstOrNull { it.id == trackId }?.savedAtMs
        val localPath = OfflineMusicStore.localFilePath(trackId, state.uid)
        recordFailedFile(trackId, FailedFileMarker(path = localPath, savedAtMs = savedAtMs))
        consecutiveFailureCount++
        if (consecutiveFailureCount >= MAX_CONSECUTIVE_FAILURES) {
            consecutiveFailureCount = 0
            store.pendingWaveAdvance = false
            store._state.update {
                it.copy(
                    wave = it.wave.copy(loading = false, error = store.strings.offlineWaveEmpty),
                    player = it.player.copy(isPlaying = false),
                )
            }
            store.showToast(store.strings.offlineWaveEmpty)
            store.stopUnavailablePlayback()
            return
        }
        replaceTailAndAdvance()
    }
}
