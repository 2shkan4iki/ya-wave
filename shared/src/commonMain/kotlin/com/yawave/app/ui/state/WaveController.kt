package com.yawave.app.ui.state

import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.RequestClass
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.WaveHelpers
import com.yawave.app.network.model.Batch
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WaveSession
import com.yawave.app.network.model.WheelItem
import com.yawave.app.network.offlineRecommenderSource
import com.yawave.app.network.runSuspendCatching
import com.yawave.app.network.tracks
import com.yawave.app.network.waveSession
import com.yawave.app.network.waveSettingGroups
import com.yawave.app.network.waveSettings
import com.yawave.app.network.wheel
import com.yawave.app.offline.OfflineWaveProgramSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val WAVE_HISTORY_LIMIT = 64
private const val MAX_ONLINE_TRANSIENT_FAILURES = 2
private const val WHEEL_REFRESH_DEBOUNCE_MS = 200L
private const val WHEEL_SAME_CONTEXT_COOLDOWN_MS = 15_000L

private data class RetainedWaveHistory(
    val queue: List<Track>,
    val index: Int,
    val shuffleOrder: List<Int>,
)

private fun retainWaveHistory(player: PlayerUiState, shuffleOrder: List<Int>, limit: Int): RetainedWaveHistory {
    if (!player.shuffle) {
        val removeCount = (player.index - limit).coerceAtLeast(0)
        val retainedQueue = if (removeCount > 0) player.queue.drop(removeCount) else player.queue
        return RetainedWaveHistory(retainedQueue, player.index - removeCount, emptyList())
    }
    val currentPosition = shuffleOrder.indexOf(player.index)
    val removeCount = (currentPosition - limit).coerceAtLeast(0)
    // An incomplete order cannot establish which tracks have already played.
    if (removeCount == 0 || shuffleOrder.size != player.queue.size ||
        shuffleOrder.toSet() != player.queue.indices.toSet()
    ) {
        return RetainedWaveHistory(player.queue, player.index, shuffleOrder)
    }
    val removed = shuffleOrder.take(removeCount).toSet()
    val newIndices = IntArray(player.queue.size) { -1 }
    val retainedQueue = buildList {
        player.queue.forEachIndexed { oldIndex, track ->
            if (oldIndex !in removed) {
                newIndices[oldIndex] = size
                add(track)
            }
        }
    }
    return RetainedWaveHistory(
        retainedQueue,
        newIndices[player.index],
        shuffleOrder.drop(removeCount).map { newIndices[it] },
    )
}

private data class SavedOnlineWaveState(
    val station: String,
    val selectedSettings: Set<String>,
    val sourceTitle: String,
    val sourceHeader: String,
    val sourceTarget: String,
)

internal class WaveController(
    private val store: AppStore,
) {
    private val offline = OfflineWaveController(store)
    private var programSyncUid: String? = null
    private var programSync: OfflineWaveProgramSync? = null
    private var batchCaptureJob: Job? = null
    private var savedOnlineWave: SavedOnlineWaveState? = null
    private var wheelJob: Job? = null
    private var wheelDirty: Boolean = false
    private var lastWheelContextKey: String? = null
    private var lastWheelRefreshMs: Long = 0L
    private var consecutiveOnlineFailures: Int = 0
    internal var pendingRemoteWaveRecommended: Track? = null

    internal fun clearPendingAdvance() {
        store.pendingWaveAdvance = false
    }

    internal fun clearSavedOnlineWave() {
        savedOnlineWave = null
        pendingRemoteWaveRecommended = null
        consecutiveOnlineFailures = 0
    }

    internal fun nextRecommendedTrackForSync(): Track? {
        val pending = pendingRemoteWaveRecommended ?: return null
        val p = store._state.value.player
        if (p.queue.any { it.id == pending.id }) return null
        return pending
    }

    internal fun adoptRemoteWaveSession(
        sessionId: String,
        station: String,
        tracks: List<Track>,
        currentIndex: Int,
        recommendedNext: Track?,
    ) {
        store.wavePlayJob?.cancel()
        store.waveMoreJob?.cancel()
        store.waveGeneration++
        val effectiveStation = station.trim().ifBlank { WAVE }
        store.activeWaveSessionId = sessionId.trim()
        store.activeWaveStation = effectiveStation
        pendingRemoteWaveRecommended = recommendedNext
        store.pendingWaveAdvance = false
        consecutiveOnlineFailures = 0
        store.pendingWaveFeedbacks.clear()
        savedOnlineWave = null
        store._state.update { st ->
            val nextWheelIdx = if (st.wave.wheel.isNotEmpty()) {
                st.wave.wheel.indexOfFirst { item ->
                    effectiveStation in item.seeds || item.station() == effectiveStation
                }.takeIf { it >= 0 } ?: st.wave.selectedWheelIndex
            } else {
                st.wave.selectedWheelIndex
            }
            st.copy(
                wave = st.wave.copy(
                    playbackMode = WavePlaybackMode.Online,
                    sessionId = store.activeWaveSessionId,
                    activeStation = effectiveStation,
                    selectedWheelIndex = nextWheelIdx,
                    tracks = tracks,
                    loading = false,
                    error = null,
                ),
            )
        }
    }

    private fun captureOnlineBatch(batch: Batch, station: String, uid: String, generation: Long) {
        if (station != WAVE || uid.isBlank() || uid != store._state.value.uid || generation != store.waveGeneration) return
        val sync = programSync?.takeIf { programSyncUid == uid } ?: OfflineWaveProgramSync(
            store = store.offlineWaveStorage,
            uid = uid,
            fetchProgram = { likes, wave, manual -> store.api.offlineRecommenderSource(likes, wave, manual) },
            downloads = { OfflineMusicStore.loadIndex(uid) },
            canFetch = {
                val state = store._state.value
                state.uid == uid &&
                    state.networkAvailable &&
                    !state.offlineMode &&
                    !store.api.protectionGuard.isBlocked(RequestClass.BackgroundAuto)
            },
            executionDispatcher = store.offlineWaveDispatcher,
        ).also { programSyncUid = uid; programSync = it }
        // Preserve receipt order even if dispatch reverses it. A later batch without
        // data must retain the payload from the preceding batch in the same session.
        val previousCapture = batchCaptureJob
        batchCaptureJob = store.scope.launch(store.offlineWaveDispatcher) {
            try {
                previousCapture?.join()
                sync.acceptBatch(batch, isCurrent = {
                    store._state.value.uid == uid && generation == store.waveGeneration
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Saving the offline reserve must not interrupt online playback.
            }
        }
    }

    internal fun resolveEffectiveWheelSeeds(
        state: AppUiState = store._state.value,
        stationOverride: String? = null,
    ): List<String> {
        val isWave = stationOverride != null || state.player.isWaveQueue
        if (!isWave) return emptyList()
        val station = stationOverride?.takeIf { it.isNotBlank() }
            ?: store.activeWaveStation.ifBlank { state.wave.activeStation }
        if (station.isBlank()) return emptyList()
        val baseSeeds = station.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val settingSeeds = if (station == WAVE) {
            state.wave.selectedSettings
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("activity:") }
                .sorted()
                .toList()
        } else {
            emptyList()
        }
        return (baseSeeds + settingSeeds).distinct()
    }

    private fun resolveWheelContextKey(state: AppUiState, seeds: List<String>): String {
        val currentTrack = state.player.currentTrack
        return when {
            seeds.isNotEmpty() -> "wave:${seeds.joinToString(",")}"
            state.player.isWaveQueue -> "wave:default"
            state.player.sourceTarget.isNotBlank() -> "queue:${state.player.sourceTarget}"
            currentTrack != null -> "track:${currentTrack.id}"
            else -> "default"
        }
    }

    private fun findMatchingWheelIndex(items: List<WheelItem>, station: String): Int? {
        if (station.isBlank() || items.isEmpty()) return null
        val normalizedTarget = JsonParsers.waveKey(
            station.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
        return items.indexOfFirst { item ->
            station in item.seeds ||
                item.station() == station ||
                item.seeds.joinToString(",") == station ||
                (normalizedTarget.isNotEmpty() && JsonParsers.waveKey(item.seeds) == normalizedTarget)
        }.takeIf { it >= 0 }
    }

    fun markWheelDirty(contextKey: String? = null) {
        if (contextKey == null || contextKey != lastWheelContextKey) {
            wheelDirty = true
        }
    }

    fun onWaveRouteEntered() {
        val state = store._state.value
        if (state.wave.wheel.isEmpty() || wheelDirty) {
            loadWave(
                silent = state.wave.wheel.isNotEmpty(),
                force = wheelDirty,
            )
        } else if (state.wave.settingGroups.isEmpty()) {
            loadWaveSettings()
        }
    }

    fun refreshAfterReconnect() {
        wheelDirty = true
        if (wheelJob?.isActive != true) {
            loadWave(
                silent = store._state.value.wave.wheel.isNotEmpty(),
                force = true,
            )
        }
    }

    fun onNonWaveQueueStarted(sourceTarget: String, trackId: String) {
        val contextKey = if (sourceTarget.isNotBlank()) "queue:$sourceTarget" else "track:$trackId"
        onPlaybackContextChanged(seeds = emptyList(), contextKey = contextKey)
    }

    private fun onPlaybackContextChanged(seeds: List<String>, contextKey: String) {
        markWheelDirty(contextKey)
        val state = store._state.value
        if (state.offlineMode || !state.networkAvailable) {
            wheelDirty = true
            return
        }
        val now = currentEpochMillis()
        if (!wheelDirty &&
            state.wave.wheel.isNotEmpty() &&
            contextKey == lastWheelContextKey &&
            (now - lastWheelRefreshMs) < WHEEL_SAME_CONTEXT_COOLDOWN_MS
        ) {
            return
        }
        loadWaveInternal(
            silent = true,
            seedsOverride = seeds,
            contextKeyOverride = contextKey,
            force = false,
            debounceMs = WHEEL_REFRESH_DEBOUNCE_MS,
        )
    }

    fun loadWave(
        silent: Boolean = false,
        seeds: List<String>? = null,
        force: Boolean = false,
    ) {
        loadWaveInternal(
            silent = silent,
            seedsOverride = seeds,
            contextKeyOverride = null,
            force = force,
            debounceMs = 0L,
        )
    }

    private fun loadWaveInternal(
        silent: Boolean,
        seedsOverride: List<String>?,
        contextKeyOverride: String?,
        force: Boolean,
        debounceMs: Long,
    ) {
        val currentState = store._state.value
        val effectiveSeeds = seedsOverride ?: resolveEffectiveWheelSeeds(currentState)
        val contextKey = contextKeyOverride ?: resolveWheelContextKey(currentState, effectiveSeeds)

        if (currentState.offlineMode || !currentState.networkAvailable) {
            wheelDirty = true
            if (!silent) {
                store.refreshOfflineDownloads()
                store._state.update { it.copy(wave = it.wave.copy(loading = false, settingsLoading = false, error = null)) }
            }
            return
        }

        val now = currentEpochMillis()
        if (silent &&
            !force &&
            !wheelDirty &&
            currentState.wave.wheel.isNotEmpty() &&
            contextKey == lastWheelContextKey &&
            (now - lastWheelRefreshMs) < WHEEL_SAME_CONTEXT_COOLDOWN_MS
        ) {
            if (currentState.wave.settingGroups.isEmpty()) {
                loadWaveSettings()
            }
            return
        }

        if (!silent) {
            store._state.update { it.copy(wave = it.wave.copy(loading = true, error = null)) }
        }

        wheelJob?.cancel()
        val requestUid = currentState.uid
        wheelJob = store.scope.launch {
            val job = coroutineContext[Job]
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val latestState = store._state.value
                if (latestState.uid != requestUid) return@launch
                if (latestState.offlineMode || !latestState.networkAvailable) {
                    wheelDirty = true
                    if (!silent) {
                        store._state.update { it.copy(wave = it.wave.copy(loading = false, error = null)) }
                    }
                    return@launch
                }

                store.api.wheel(effectiveSeeds).onSuccess { items ->
                    if (!isActive || wheelJob !== job) return@launch
                    if (store._state.value.uid != requestUid) return@onSuccess
                    wheelDirty = false
                    lastWheelContextKey = contextKey
                    lastWheelRefreshMs = currentEpochMillis()
                    store._state.update { st ->
                        val effectiveItems = if (items.isEmpty() && st.wave.wheel.isNotEmpty()) {
                            st.wave.wheel
                        } else {
                            items
                        }
                        val station = store.activeWaveStation.ifBlank {
                            if (st.player.isWaveQueue) st.wave.activeStation else ""
                        }
                        val matchedIdx = if (station.isNotBlank()) {
                            findMatchingWheelIndex(effectiveItems, station)
                        } else {
                            null
                        }
                        val nextSelectedIndex = when {
                            matchedIdx != null -> matchedIdx
                            effectiveItems.isEmpty() -> 0
                            else -> st.wave.selectedWheelIndex.coerceIn(effectiveItems.indices)
                        }
                        val matchedName = matchedIdx?.let { effectiveItems.getOrNull(it)?.name }?.takeIf { it.isNotBlank() }
                        val wheelChanged = effectiveItems != st.wave.wheel
                        val indexChanged = nextSelectedIndex != st.wave.selectedWheelIndex
                        val nextWave = if (wheelChanged || indexChanged || (!silent && st.wave.loading)) {
                            st.wave.copy(
                                wheel = effectiveItems,
                                selectedWheelIndex = nextSelectedIndex,
                                loading = if (silent) st.wave.loading else false,
                            )
                        } else {
                            st.wave
                        }
                        val nextPlayer = if (st.player.isWaveQueue &&
                            matchedName != null &&
                            (st.player.sourceTitle.isBlank() || st.player.sourceTitle == store.strings.myWave)
                        ) {
                            st.player.copy(sourceTitle = matchedName)
                        } else {
                            st.player
                        }
                        if (nextWave === st.wave && nextPlayer === st.player) {
                            st
                        } else {
                            st.copy(wave = nextWave, player = nextPlayer)
                        }
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    if (!isActive || wheelJob !== job) return@launch
                    if (store._state.value.uid != requestUid) return@onFailure
                    wheelDirty = true
                    if (!silent) {
                        store._state.update { it.copy(wave = it.wave.copy(loading = false, error = err.message)) }
                    }
                }
            } finally {
                if (wheelJob === job) {
                    wheelJob = null
                }
            }
        }
        if (currentState.wave.settingGroups.isEmpty()) {
            loadWaveSettings()
        }
    }

    fun selectWheelItem(index: Int) {
        val wheel = store._state.value.wave.wheel
        if (index !in wheel.indices) return
        store._state.update { it.copy(wave = it.wave.copy(selectedWheelIndex = index)) }
    }

    fun startOfflineWave() {
        savedOnlineWave = null
        offline.start(WAVE)
    }

    fun playWave(
        seedOverride: List<String>? = null,
        titleOverride: String? = null,
        headerOverride: String? = null,
        resetSettings: Boolean = false,
    ) {
        val item = store._state.value.wave.selectedItem
        val seeds = seedOverride?.takeIf { it.isNotEmpty() }
            ?: item?.seeds?.takeIf { it.isNotEmpty() }
            ?: listOf(WAVE)
        val stationKey = seeds.joinToString(",")
        val currentState = store._state.value
        if (store.wavePlayJob?.isActive == true &&
            currentState.wave.loading &&
            currentState.wave.activeStation == stationKey &&
            stationKey == WAVE &&
            resetSettings
        ) {
            return
        }
        savedOnlineWave = null
        if (currentState.offlineMode || !currentState.networkAvailable) {
            offline.start(stationKey)
            return
        }
        val settings = if (resetSettings) {
            emptyList()
        } else {
            store._state.value.wave.selectedSettings
                .filter { it.isNotEmpty() && !it.startsWith("activity:") }
        }
        val sessionMode = if (stationKey == WAVE) {
            if (resetSettings || settings.isNotEmpty() || store._state.value.wave.settingGroups.isNotEmpty()) {
                WaveSession.Tuned(settings)
            } else {
                WaveSession.New
            }
        } else {
            WaveSession.New
        }
        store._state.update {
            it.copy(
                wave = it.wave.copy(
                    loading = true,
                    error = null,
                    activeStation = stationKey,
                    selectedSettings = if (resetSettings) emptySet() else it.wave.selectedSettings,
                ),
            )
        }
        store.wavePlayJob?.cancel()
        store.waveMoreJob?.cancel()
        val reqGen = ++store.waveGeneration
        val requestUid = store._state.value.uid
        store.pendingWaveAdvance = false
        consecutiveOnlineFailures = 0
        store.pendingWaveFeedbacks.clear()
        store.wavePlayJob = store.scope.launch {
            val result = withTimeoutOrNull(10_000L) { store.api.waveSession(station = stationKey, session = sessionMode) }
                ?: Result.failure(IllegalStateException(store.strings.waveStartFailed))
            result.onSuccess { batch ->
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid) return@onSuccess
                val liked = batchLikes(batch.liked.toSet())
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid) return@onSuccess
                captureOnlineBatch(batch, stationKey, requestUid, reqGen)
                store.activeWaveSessionId = batch.session
                store.activeWaveStation = stationKey
                store.pendingWaveFeedbacks.clear()
                store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(
                    kind = "radioStarted",
                    from = "desktop_win-home-playlist_of_the_day-default",
                )
                store._state.update {
                    it.copy(
                        likedTrackIds = it.likedTrackIds + liked,
                        wave = it.wave.copy(
                            playbackMode = WavePlaybackMode.Online,
                            sessionId = batch.session,
                            activeStation = stationKey,
                            tracks = batch.tracks,
                            loading = false,
                        ),
                    )
                }
                if (batch.tracks.isNotEmpty()) {
                    store.offlineReserve?.offerWave(batch.tracks)
                    store.playQueueInternal(
                        tracks = batch.tracks,
                        startIndex = 0,
                        sourceTitle = titleOverride ?: item?.name ?: store.strings.myWave,
                        sourceHeader = headerOverride ?: store.strings.myWave,
                        sourceTarget = "station:$stationKey",
                        isWave = true,
                    )
                    maybeFetchMoreWaveTracks()
                    val wheelSeeds = resolveEffectiveWheelSeeds(store._state.value, stationOverride = stationKey)
                    onPlaybackContextChanged(
                        seeds = wheelSeeds,
                        contextKey = "wave:${wheelSeeds.joinToString(",")}",
                    )
                } else {
                    store._state.update { it.copy(wave = it.wave.copy(loading = false, error = store.strings.waveStartFailed)) }
                    store.showToast(store.strings.waveStartFailed)
                }
            }.onFailure { err ->
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid) return@onFailure
                if (err is ApiProtectionException) {
                    val msg = store.localizedProtectionMessage(err)
                    store.pendingWaveAdvance = false
                    store._state.update { it.copy(wave = it.wave.copy(loading = false, error = msg)) }
                    store.showToast(msg)
                    return@onFailure
                }
                if (store._state.value.uid.isBlank()) {
                    store._state.update { it.copy(wave = it.wave.copy(loading = false, error = store.strings.authRequired)) }
                    store.showToast(store.strings.authRequired)
                    return@onFailure
                }
                if (stationKey == WAVE) {
                    offline.start(stationKey)
                    return@onFailure
                }
                store._state.update { it.copy(wave = it.wave.copy(loading = false, error = err.message)) }
                store.showToast(err.message ?: store.strings.waveStartFailed)
            }
        }
    }

    fun recordWaveFeedback(kind: String, track: Track?, playedSec: Float? = null) {
        if (!store._state.value.player.isWaveQueue || store.activeWaveStation.isEmpty()) return
        store.recordLocalWaveFeedback(kind, track)
        if (store._state.value.wave.playbackMode == WavePlaybackMode.Offline) return
        val lengthSec = track?.durationMs?.takeIf { it > 0L }?.let { it.toDouble() / 1000.0 }
        store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(
            kind = kind,
            track = track?.fullId(),
            played = playedSec?.toDouble(),
            length = lengthSec,
            batchId = track?.batchId.orEmpty(),
            from = "desktop_win-home-playlist_of_the_day-default",
        )
        if (store.pendingWaveFeedbacks.size > 32) {
            store.pendingWaveFeedbacks.removeAt(0)
        }
    }

    fun remainingWaveTracks(p: PlayerUiState): Int {
        if (p.queue.isEmpty() || p.index < 0) return 0
        if (p.shuffle && store.shuffleOrder.isNotEmpty()) {
            val pos = store.shuffleOrder.indexOf(p.index)
            return if (pos >= 0) (store.shuffleOrder.lastIndex - pos).coerceAtLeast(0) else 0
        }
        return (p.queue.lastIndex - p.index).coerceAtLeast(0)
    }

    fun maybeFetchMoreWaveTracks(advanceOnArrival: Boolean = false) {
        val p = store._state.value.player
        if (!p.isWaveQueue || store.activeWaveStation.isEmpty()) return
        if (store._state.value.wave.playbackMode == WavePlaybackMode.Offline) {
            offline.refill(advanceOnArrival)
            return
        }
        if (store._state.value.offlineMode || !store._state.value.networkAvailable) {
            offline.start(store.activeWaveStation, keepCurrent = true, advance = advanceOnArrival)
            return
        }
        if (advanceOnArrival) {
            store.pendingWaveAdvance = true
        }
        if (!advanceOnArrival && remainingWaveTracks(p) > 2) return

        val pendingRec = pendingRemoteWaveRecommended
        if (pendingRec != null) {
            pendingRemoteWaveRecommended = null
            val upcomingIds = p.queue.drop(p.index.coerceAtLeast(0)).mapTo(mutableSetOf()) { it.id }
            if (pendingRec.id !in upcomingIds) {
                var appendedIndex = p.queue.size
                store._state.update { st ->
                    val pl = st.player
                    appendedIndex = pl.queue.size
                    val updatedQueue = pl.queue + pendingRec
                    if (pl.shuffle && store.shuffleOrder.isNotEmpty()) {
                        store.shuffleOrder = store.shuffleOrder + appendedIndex
                    }
                    st.copy(
                        wave = st.wave.copy(
                            sessionId = store.activeWaveSessionId,
                            tracks = updatedQueue,
                        ),
                        player = pl.copy(queue = updatedQueue),
                    )
                }
                store.observeUpcomingQueueForSlopless(store._state.value.player.queue, store._state.value.player.index)
                store.recomputeActiveDjPlan()
                store.scheduleNextTrackAnalysisIfNeeded()
                store.syncHostQueueToRoom()
                store.cloudSyncController.onLocalWaveQueueExtended()
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    store.selectQueueIndexInternal(appendedIndex, recordFeedback = false)
                }
                return
            }
        }

        if (store.waveMoreJob?.isActive == true) return

        val reqGen = store.waveGeneration
        val requestUid = store._state.value.uid
        val station = store.activeWaveStation
        val sessionId = store.activeWaveSessionId
        val queueIds = p.queue.takeLast(100).map { it.fullId() }
        val feedbacks = store.pendingWaveFeedbacks.toList()
        store.pendingWaveFeedbacks.clear()
        val sessionArg = if (sessionId.isNotEmpty()) WaveSession.Next(sessionId) else WaveSession.New

        store.waveMoreJob = store.scope.launch {
            val result = withTimeoutOrNull(10_000L) { store.api.waveSession(
                station = station,
                session = sessionArg,
                queue = queueIds,
                feedbacks = feedbacks,
            ) } ?: Result.failure(IllegalStateException(store.strings.waveNextLoadFailed))
            result.onSuccess { batch ->
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid || !store._state.value.player.isWaveQueue) return@onSuccess
                val liked = batchLikes(batch.liked.toSet())
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid) return@onSuccess
                captureOnlineBatch(batch, station, requestUid, reqGen)
                val curPlayer = store._state.value.player
                val upcomingIds = curPlayer.queue
                    .drop(curPlayer.index.coerceAtLeast(0))
                    .mapTo(mutableSetOf()) { it.id }
                val freshTracks = batch.tracks.filter { it.id !in upcomingIds }
                    .ifEmpty { batch.tracks }
                if (freshTracks.isEmpty()) {
                    if (store.pendingWaveAdvance) {
                        store.pendingWaveAdvance = false
                        store._state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    }
                    return@onSuccess
                }
                if (batch.session.isNotEmpty()) {
                    store.activeWaveSessionId = batch.session
                }
                var firstFreshIndex = curPlayer.queue.size
                store._state.update { st ->
                    val pl = st.player
                    // Reserve one history slot for the current track when advancing on arrival.
                    val historyLimit = WAVE_HISTORY_LIMIT - if (store.pendingWaveAdvance) 1 else 0
                    val retained = retainWaveHistory(pl, store.shuffleOrder, historyLimit)
                    firstFreshIndex = retained.queue.size
                    val updatedQueue = retained.queue + freshTracks
                    if (pl.shuffle && store.shuffleOrder.isNotEmpty()) {
                        store.shuffleOrder = retained.shuffleOrder + (firstFreshIndex until updatedQueue.size)
                    }
                    st.copy(
                        likedTrackIds = st.likedTrackIds + liked,
                        wave = st.wave.copy(
                            sessionId = store.activeWaveSessionId,
                            tracks = updatedQueue,
                        ),
                        player = pl.copy(queue = updatedQueue, index = retained.index),
                    )
                }
                store.offlineReserve?.offerWave(freshTracks)
                store.observeUpcomingQueueForSlopless(store._state.value.player.queue, store._state.value.player.index)
                store.recomputeActiveDjPlan()
                store.scheduleNextTrackAnalysisIfNeeded()
                store.syncHostQueueToRoom()
                store.cloudSyncController.onLocalWaveQueueExtended()
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    store.selectQueueIndexInternal(firstFreshIndex, recordFeedback = false)
                }
            }.onFailure { err ->
                if (reqGen != store.waveGeneration || requestUid != store._state.value.uid) return@onFailure
                if (err is ApiProtectionException) {
                    val msg = store.localizedProtectionMessage(err)
                    val shouldStop = store.pendingWaveAdvance
                    store.pendingWaveAdvance = false
                    store._state.update {
                        it.copy(
                            wave = it.wave.copy(loading = false, error = msg),
                            player = if (shouldStop) it.player.copy(isPlaying = false) else it.player,
                        )
                    }
                    store.showToast(msg)
                    return@onFailure
                }
                if (station == WAVE && store._state.value.uid.isNotBlank()) {
                    offline.start(station, keepCurrent = true, advance = store.pendingWaveAdvance)
                    return@onFailure
                }
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    store._state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    store.showToast(err.message ?: store.strings.waveNextLoadFailed)
                }
            }
        }
    }

    private suspend fun batchLikes(ids: Set<String>): Set<String> {
        val snapshot = store.offlineReactions?.snapshot()
        val intents = snapshot?.let { it.acknowledged + it.pending }.orEmpty()
        return ids.filterTo(mutableSetOf()) { id ->
            id !in store._state.value.dislikedTrackIds && intents[id]?.liked != false
        }
    }

    /** Degrade only this source; API calls elsewhere remain available. */
    fun validateOfflineSelection(track: Track): Boolean {
        val state = store._state.value
        if (!state.player.isWaveQueue || state.wave.playbackMode != WavePlaybackMode.Offline || offline.canPlay(track.id)) return true
        offline.replaceTailAndAdvance()
        return false
    }

    fun playbackUnavailable(track: Track?, cause: Throwable? = null): Boolean {
        if (cause is ApiProtectionException) return false
        val state = store._state.value
        if (!state.player.isPlaying || !state.player.isWaveQueue || store.activeWaveStation != WAVE || state.uid.isBlank() || track == null) return false
        if (state.wave.playbackMode == WavePlaybackMode.Offline) {
            offline.failed(track.id)
        } else if (state.networkAvailable && !state.offlineMode) {
            consecutiveOnlineFailures++
            if (consecutiveOnlineFailures <= MAX_ONLINE_TRANSIENT_FAILURES) {
                val nextIdx = store.computeNextIndex(
                    state.player.copy(repeatMode = RepeatMode.Off),
                    reshuffleOnWrap = false,
                )
                if (nextIdx != null && nextIdx != state.player.index) {
                    store.selectQueueIndexInternal(nextIdx, recordFeedback = false)
                } else {
                    maybeFetchMoreWaveTracks(advanceOnArrival = true)
                }
            } else {
                consecutiveOnlineFailures = 0
                val local = store.hasPlausibleOfflineTrack(track, state.uid)
                offline.start(WAVE, keepCurrent = true, advance = !local)
                if (local) store.startTrackPlayback(track, startPositionSec = store.playbackPositionSec.value)
            }
        } else {
            consecutiveOnlineFailures = 0
            val local = store.hasPlausibleOfflineTrack(track, state.uid)
            offline.start(WAVE, keepCurrent = true, advance = !local)
            if (local) store.startTrackPlayback(track, startPositionSec = store.playbackPositionSec.value)
        }
        return true
    }

    internal fun switchToOfflineForAutoOffline(): Boolean {
        val state = store._state.value
        if (!state.player.isWaveQueue || state.uid.isBlank()) return false
        if (state.wave.playbackMode == WavePlaybackMode.Offline) return true
        val hasOfflineTracks = state.downloadedTracks.isNotEmpty() ||
            OfflineMusicStore.loadIndex(state.uid).isNotEmpty() ||
            !(store.offlineWaveCandidates?.invoke().isNullOrEmpty())
        if (!hasOfflineTracks) return false

        val stationToSave = store.activeWaveStation
            .ifBlank { state.wave.activeStation }
            .ifBlank { WAVE }
        savedOnlineWave = SavedOnlineWaveState(
            station = stationToSave,
            selectedSettings = state.wave.selectedSettings,
            sourceTitle = state.player.sourceTitle,
            sourceHeader = state.player.sourceHeader,
            sourceTarget = state.player.sourceTarget,
        )

        val currentTrack = state.player.currentTrack
        if (!state.player.isPlaying && currentTrack == null) return false
        val isCurrentLocal = currentTrack?.let {
            store.hasPlausibleOfflineTrack(it, state.uid)
        } == true
        val isAudioActive = store.audioPlayer?.state?.value?.let {
            it.status == PlaybackStatus.Playing && !it.buffering
        } ?: state.player.isPlaying

        val shouldAdvance = state.player.isPlaying && !isCurrentLocal && !isAudioActive
        offline.start(WAVE, keepCurrent = true, advance = shouldAdvance)
        return true
    }

    fun onOfflineWaveTrackPlaying() {
        consecutiveOnlineFailures = 0
        offline.resetConsecutiveFailures()
    }

    /** Publish a fresh tail only after a usable online batch arrives. */
    fun reconnect() {
        val state = store._state.value
        if (state.offlineMode || !state.player.isWaveQueue || state.wave.playbackMode != WavePlaybackMode.Offline) return
        if (store.api.protectionGuard.isBlocked(RequestClass.Wave)) return
        store.wavePlayJob?.cancel()
        val generation = store.waveGeneration
        val requestUid = state.uid
        val saved = savedOnlineWave
        val targetStation = saved?.station?.takeIf { it.isNotBlank() } ?: WAVE
        val targetSettings = saved?.selectedSettings ?: state.wave.selectedSettings
        val filteredSettings = targetSettings.filter { it.isNotEmpty() && !it.startsWith("activity:") }
        val sessionMode = if (targetStation == WAVE && filteredSettings.isNotEmpty()) {
            WaveSession.Tuned(filteredSettings)
        } else {
            WaveSession.New
        }
        store.wavePlayJob = store.scope.launch {
            val batch = withTimeoutOrNull(10_000L) {
                store.api.waveSession(targetStation, sessionMode).getOrNull()
            } ?: return@launch
            if (batch.tracks.isEmpty() || generation != store.waveGeneration || requestUid != store._state.value.uid || store._state.value.offlineMode ||
                !store._state.value.player.isWaveQueue || store._state.value.wave.playbackMode != WavePlaybackMode.Offline) return@launch
            store.waveMoreJob?.cancel()
            val onlineGeneration = ++store.waveGeneration
            captureOnlineBatch(batch, targetStation, requestUid, onlineGeneration)
            val shouldAdvance = store.pendingWaveAdvance && store._state.value.player.isPlaying
            store.pendingWaveAdvance = false
            consecutiveOnlineFailures = 0
            store.activeWaveSessionId = batch.session
            store.activeWaveStation = targetStation
            savedOnlineWave = null
            store.pendingWaveFeedbacks.clear()
            store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(kind = "radioStarted", from = "desktop_win-home-playlist_of_the_day-default")
            store._state.update { st ->
                val p = st.player
                val tail = batch.tracks.filter { it.id != p.currentTrack?.id }.ifEmpty { batch.tracks }
                val queue = p.queue.take(p.index + 1) + tail
                st.copy(
                    player = p.copy(
                        queue = queue,
                        sourceTitle = saved?.sourceTitle ?: p.sourceTitle,
                        sourceHeader = saved?.sourceHeader ?: p.sourceHeader,
                        sourceTarget = saved?.sourceTarget ?: p.sourceTarget,
                    ),
                    wave = st.wave.copy(
                        playbackMode = WavePlaybackMode.Online,
                        sessionId = batch.session,
                        activeStation = targetStation,
                        selectedSettings = targetSettings,
                        tracks = queue,
                        error = null,
                        loading = false,
                    ),
                )
            }
            store.offlineReserve?.offerWave(batch.tracks)
            store.recomputeActiveDjPlan()
            store.scheduleNextTrackAnalysisIfNeeded()
            store.syncHostQueueToRoom()
            store.persistSettingsDebounced()
            val wheelSeeds = resolveEffectiveWheelSeeds(store._state.value, stationOverride = targetStation)
            onPlaybackContextChanged(
                seeds = wheelSeeds,
                contextKey = "wave:${wheelSeeds.joinToString(",")}",
            )
            if (shouldAdvance) store.selectQueueIndexInternal(store._state.value.player.index + 1, recordFeedback = false)
        }
    }

    fun loadWaveSettings() {
        if (store._state.value.offlineMode || !store._state.value.networkAvailable || store._state.value.wave.playbackMode == WavePlaybackMode.Offline) return
        if (store._state.value.wave.settingsLoading) return
        store._state.update { it.copy(wave = it.wave.copy(settingsLoading = true, settingsError = null)) }
        store.waveSettingsJob?.cancel()
        store.waveSettingsJob = store.scope.launch {
            store.api.waveSettingGroups().onSuccess { groups ->
                val serverActive = runSuspendCatching { store.api.waveSettings() }.getOrDefault(emptyList())
                store._state.update { st ->
                    val currentStation = st.wave.activeStation
                    val synced = buildSet {
                        if (st.wave.selectedSettings.isNotEmpty()) {
                            addAll(st.wave.selectedSettings)
                        } else {
                            addAll(serverActive.filter { it.isNotEmpty() })
                            if (currentStation.startsWith("activity:")) {
                                add(currentStation)
                            }
                        }
                    }
                    st.copy(
                        wave = st.wave.copy(
                            settingGroups = groups,
                            selectedSettings = synced,
                            settingsLoading = false,
                            settingsError = null,
                        ),
                    )
                }
            }.onFailure { err ->
                store._state.update {
                    it.copy(
                        wave = it.wave.copy(
                            settingsLoading = false,
                            settingsError = err.message ?: store.strings.waveSettingsLoadFailed,
                        ),
                    )
                }
            }
        }
    }

    fun selectWaveSettingOption(groupIndex: Int, optionIndex: Int) {
        val groups = store._state.value.wave.settingGroups
        val group = groups.getOrNull(groupIndex) ?: return
        val option = group.options.getOrNull(optionIndex) ?: return
        val isActivity = option.seed.startsWith("activity:")
        var activatedActivity: com.yawave.app.network.model.WaveSettingOption? = null

        store._state.update { st ->
            val next = st.wave.selectedSettings.toMutableSet()
            if (isActivity) {
                val wasSelected = option.seed in next
                next.removeAll { it.startsWith("activity:") }
                if (!wasSelected) {
                    next.add(option.seed)
                    activatedActivity = option
                }
            } else {
                group.options.forEach { opt ->
                    if (opt.seed.isNotEmpty()) next.remove(opt.seed)
                }
                next.removeAll { it.startsWith("activity:") }
                if (!option.any && option.seed.isNotEmpty()) {
                    next.add(option.seed)
                }
            }
            st.copy(wave = st.wave.copy(selectedSettings = next))
        }

        val act = activatedActivity
        if (act != null) {
            playWave(
                seedOverride = listOf(act.seed),
                titleOverride = act.name,
                headerOverride = store.strings.myWave,
            )
        } else {
            playWave(
                seedOverride = listOf(WAVE),
                titleOverride = store.strings.myWave,
                headerOverride = store.strings.myWave,
            )
        }
    }

    fun toggleWaveSetting(seed: String) {
        val groups = store._state.value.wave.settingGroups
        val gIdx = groups.indexOfFirst { g -> g.options.any { it.seed == seed } }
        if (gIdx >= 0) {
            val oIdx = groups[gIdx].options.indexOfFirst { it.seed == seed }
            if (oIdx >= 0) {
                val group = groups[gIdx]
                val option = group.options[oIdx]
                store._state.update { st ->
                    val next = st.wave.selectedSettings.toMutableSet()
                    val wasSelected = seed in next
                    group.options.forEach { if (it.seed.isNotEmpty()) next.remove(it.seed) }
                    if (!wasSelected && !option.any && seed.isNotEmpty()) {
                        next.add(seed)
                    }
                    st.copy(wave = st.wave.copy(selectedSettings = next))
                }
                onWaveSettingsChanged()
                return
            }
        }
        store._state.update { st ->
            val next = st.wave.selectedSettings.toMutableSet()
            if (seed in next) next.remove(seed) else if (seed.isNotEmpty()) next.add(seed)
            st.copy(wave = st.wave.copy(selectedSettings = next))
        }
        onWaveSettingsChanged()
    }

    fun clearWaveSettings() {
        store._state.update { it.copy(wave = it.wave.copy(selectedSettings = emptySet())) }
        onWaveSettingsChanged()
    }

    private fun onWaveSettingsChanged() {
        val st = store._state.value
        val activeStation = store.activeWaveStation.ifBlank { st.wave.activeStation }
        val wheelSeeds = resolveEffectiveWheelSeeds(st, stationOverride = activeStation.ifBlank { WAVE })
        val contextKey = "wave:${wheelSeeds.joinToString(",")}"
        markWheelDirty(contextKey)
        if (st.player.isWaveQueue && activeStation == WAVE) {
            onPlaybackContextChanged(seeds = wheelSeeds, contextKey = contextKey)
        }
    }

    // ---------- Player ----------
}
