package com.yawave.app.offline

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.network.tracks
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Process-lifetime driver; OS workers can use the same coordinator without creating an AppStore. */
class OfflineReserveRuntime(
    private val uid: String,
    private val api: YaMusicApi,
    private val scope: CoroutineScope,
    private val store: OfflineWaveStore,
    private val canRun: () -> Boolean,
    private val isAccountActive: () -> Boolean,
    private val onCatalogChanged: () -> Unit = {},
    private val onSettings: (OfflineWaveSettings) -> Unit = {},
    speedLimitKbps: () -> Int = { 0 },
    downloadSpeedLimiter: DownloadSpeedLimiter = DownloadSpeedLimiter(),
    progress: (Track?, Float) -> Unit = { _, _ -> },
    catalog: OfflineReserveCatalog = PlatformOfflineReserveCatalog(uid),
    downloader: (suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload)? = null,
    @Suppress("UNUSED_PARAMETER")
    isManualDownloadActive: () -> Boolean = { false },
    uncensoredTracks: () -> Boolean = { FckCensorService.enabled },
) {
    @Volatile private var closed = false
    private val ioDispatcher: CoroutineDispatcher =
        (scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher)
            ?.takeIf { it.toString().contains("TestDispatcher") }
            ?: offlineIoDispatcher
    private var loop: Job? = null
    private var likesJob: Job? = null
    private var waveTracks: List<Track> = emptyList()
    @Volatile private var waveGeneration = 0L
    private var likedIds: Set<String> = emptySet()
    @Volatile private var likesGeneration = 0L
    private val likesMutex = Mutex()
    private val settingsMutex = Mutex()
    private val pendingLikes = MutableStateFlow<Set<String>>(emptySet())
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val coordinator = OfflineReserveCoordinator(
        uid = uid, store = store, catalog = catalog,
        canRun = { !closed && canRun() }, isAccountActive = { !closed && isAccountActive() },
        protectionGuard = api.protectionGuard,
        downloader = downloader ?: { track, owner ->
            downloadOfflineReserveTrack(api, uid, track, owner, speedLimitKbps, downloadSpeedLimiter,
                onProgress = { fraction -> progress(track, fraction) },
                uncensoredTracks = uncensoredTracks(),
            )
        },
    )

    fun start() {
        if (closed) return
        scope.launch(ioDispatcher) {
            safely { onSettings(store.load(uid).settings) }
            refreshOfflineReserveBackgroundWork()
            resume()
        }
    }

    fun resume() {
        if (closed) return
        wake.trySend(Unit)
        if (loop?.isActive == true) return
        loop = scope.launch(ioDispatcher) {
            while (isActive && !closed && isAccountActive()) {
                var wakeDelayMs = DEFAULT_WAKE_DELAY_MS
                if (canRun()) safely {
                    fetchPendingLikes()
                    val result = coordinator.runPending()
                    if (result.likesQuotaReached) {
                        likesGeneration++
                        pendingLikes.value = emptySet()
                        likesJob?.cancel()
                        likesJob = null
                    }
                    if (result.completed > 0) onCatalogChanged()
                    if (result.completed > 0 || result.failed > 0) refreshOfflineReserveBackgroundWork()
                    result.blockedUntilMs?.let { blockedUntil ->
                        val remaining = blockedUntil - currentEpochMillis()
                        if (remaining > 0L) {
                            wakeDelayMs = remaining.coerceIn(DEFAULT_WAKE_DELAY_MS, MAX_BLOCKED_WAKE_DELAY_MS)
                        }
                    }
                }
                withTimeoutOrNull(wakeDelayMs) { wake.receive() }
            }
        }
    }

    fun pause() {
        coordinator.cancel()
        loop?.cancel()
        loop = null
        likesJob?.cancel()
        likesJob = null
    }

    fun close() {
        closed = true
        pause()
    }

    fun offerWave(tracks: List<Track>) {
        waveTracks = tracks
        if (closed || tracks.isEmpty()) return
        val generation = waveGeneration
        scope.launch(ioDispatcher) {
            safely {
                if (generation == waveGeneration && coordinator.offerTracks(tracks, OfflineTrackOwner.AutoWave) > 0) {
                    refreshOfflineReserveBackgroundWork()
                }
            }
            resume()
        }
    }

    fun offerLikes(ids: Collection<String>) {
        likedIds = ids.filterTo(mutableSetOf()) { it.isNotBlank() }
        pendingLikes.value = likedIds
        val generation = ++likesGeneration
        likesJob?.cancel()
        likesJob = null
        if (closed) return
        scope.launch(ioDispatcher) {
            safely {
                likesMutex.withLock {
                    if (closed || generation != likesGeneration) return@withLock
                    store.update(uid) { state -> state.copy(downloadJobs = state.downloadJobs.filter {
                        it.owner != OfflineTrackOwner.AutoLikes || it.trackId in likedIds
                    }) }
                    refreshOfflineReserveBackgroundWork()
                }
            }
            resume()
        }
    }

    private suspend fun fetchPendingLikes() {
        if (pendingLikes.value.isEmpty() || likesJob?.isActive == true || closed || !canRun() || !isAccountActive()) return
        if (!store.load(uid).settings.autoLikesEnabled) return
        val generation = likesGeneration
        likesJob = scope.launch(ioDispatcher) {
            var queued = false
            safely {
                val wanted = pendingLikes.value
                for (chunk in wanted.toList().chunked(100)) {
                    if (closed || !canRun() || !isAccountActive()) return@safely
                    val tracks = try {
                        api.tracks(chunk).getOrThrow()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: ApiProtectionException) {
                        break
                    }
                    likesMutex.withLock {
                        if (closed || generation != likesGeneration) return@safely
                        coordinator.offerTracks(tracks.filter { it.id in likedIds }, OfflineTrackOwner.AutoLikes)
                        pendingLikes.update { it - chunk.toSet() }
                        queued = true
                        refreshOfflineReserveBackgroundWork()
                    }
                }
            }
            if (queued) resume()
        }
    }

    fun clearPending() = prunePending(null)

    fun removePending(trackId: String) = prunePending(trackId)

    private fun prunePending(trackId: String?) {
        if (closed) return
        coordinator.cancel()
        likesGeneration++
        waveGeneration++
        likesJob?.cancel()
        likesJob = null
        likedIds = likedIds.filterTo(mutableSetOf()) { trackId != null && it != trackId }
        pendingLikes.update { ids -> ids.filterTo(mutableSetOf()) { trackId != null && it != trackId } }
        waveTracks = waveTracks.filter { trackId != null && it.id != trackId }
        scope.launch(ioDispatcher) {
            safely {
                likesMutex.withLock {
                    store.update(uid) { state -> state.copy(downloadJobs = state.downloadJobs.filter {
                        trackId != null && it.trackId != trackId
                    }) }
                    refreshOfflineReserveBackgroundWork()
                }
            }
            resume()
        }
    }

    fun updateSettings(transform: (OfflineWaveSettings) -> OfflineWaveSettings) {
        if (closed) return
        scope.launch(ioDispatcher) {
            safely {
                settingsMutex.withLock {
                    val snapshot = store.update(uid) { previous ->
                        val settings = transform(previous.settings)
                        previous.copy(settings = settings, downloadJobs = previous.downloadJobs.filter {
                            when (it.owner) {
                                OfflineTrackOwner.AutoWave -> settings.autoWaveEnabled
                                OfflineTrackOwner.AutoLikes -> settings.autoLikesEnabled
                                OfflineTrackOwner.Manual -> false
                            }
                        })
                    }
                    onSettings(snapshot.settings)
                    refreshOfflineReserveBackgroundWork()
                }
            }
            pause()
            safely { if (coordinator.trimToQuota() > 0) onCatalogChanged() }
            pendingLikes.value = likedIds
            offerWave(waveTracks)
            resume()
        }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {
            // Durable jobs retain their retry deadline; the next foreground wake can retry storage/network failures.
        }
    }

    private companion object {
        const val DEFAULT_WAKE_DELAY_MS = 30_000L
        const val MAX_BLOCKED_WAKE_DELAY_MS = 15L * 60_000L
    }
}
