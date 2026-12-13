package com.yawave.app.offline

import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalAtomicApi::class)
internal class OfflineReserveDownloadBridgeReporter(
    private val canEmitProgress: () -> Boolean,
    private val canEmitEnd: () -> Boolean,
) {
    private val lock = AtomicBoolean(false)
    private var emittedActive: Boolean = false
    private var sessionActive: Boolean = false
    private var completedCount: Int = 0
    private var totalCount: Int = 0
    private var currentTrackId: String? = null
    private var lastUpdateMs: Long = 0L
    private var lastOverallProgress: Float = -1f

    private data class BridgeSnapshot(
        val activeCount: Int,
        val completedCount: Int,
        val totalCount: Int,
        val overallProgress: Float,
        val currentTrackTitle: String,
        val currentTrackArtist: String,
    )

    private inline fun <T> withReporterLock(block: () -> T): T {
        while (!lock.compareAndSet(expectedValue = false, newValue = true)) {
            // Brief spin to serialize pure in-memory state transitions across threads.
        }
        return try {
            block()
        } finally {
            lock.store(false)
        }
    }

    fun onTrackStarted(track: Track, remainingJobsCount: Int) {
        val allowed = canEmitProgress()
        val nowMs = currentEpochMillis()
        val snapshot = withReporterLock {
            sessionActive = true
            val estimatedTotal = completedCount + remainingJobsCount.coerceAtLeast(1)
            totalCount = maxOf(totalCount, estimatedTotal)
            if (!allowed) null else buildSnapshotLocked(track = track, fraction = 0f, force = true, nowMs = nowMs)
        }
        snapshot?.let(::dispatchSnapshot)
    }

    fun onTrackProgress(track: Track, fraction: Float) {
        if (!canEmitProgress()) return
        val nowMs = currentEpochMillis()
        val snapshot = withReporterLock {
            buildSnapshotLocked(track = track, fraction = fraction, force = false, nowMs = nowMs)
        }
        snapshot?.let(::dispatchSnapshot)
    }

    fun onTrackCompleted() {
        withReporterLock {
            if (sessionActive) {
                completedCount++
            }
        }
    }

    fun resetAndFinish() {
        val hadEmitted = withReporterLock {
            val emitted = emittedActive
            sessionActive = false
            emittedActive = false
            completedCount = 0
            totalCount = 0
            currentTrackId = null
            lastUpdateMs = 0L
            lastOverallProgress = -1f
            emitted
        }
        if (hadEmitted && canEmitEnd()) {
            OfflineDownloadBridge.updateProgress(
                activeCount = 0,
                completedCount = 0,
                totalCount = 0,
                overallProgress = 0f,
                currentTrackTitle = "",
                currentTrackArtist = "",
                isActive = false,
            )
        }
    }

    private fun buildSnapshotLocked(
        track: Track,
        fraction: Float,
        force: Boolean,
        nowMs: Long,
    ): BridgeSnapshot? {
        if (!sessionActive) return null
        val safeFraction = fraction.coerceIn(0f, 1f)
        val safeTotal = totalCount.coerceAtLeast(completedCount + 1)
        val overallProgress = ((completedCount + safeFraction) / safeTotal.toFloat()).coerceIn(0f, 1f)
        if (!force && emittedActive) {
            val delta = abs(overallProgress - lastOverallProgress)
            val elapsed = nowMs - lastUpdateMs
            if (elapsed < 400L && overallProgress < 1f && track.id == currentTrackId) {
                return null
            }
            if (delta < 0.01f && elapsed < 1_000L && track.id == currentTrackId) {
                return null
            }
        }
        val artist = track.artists.ifBlank { track.artistList.joinToString(", ") { it.name } }
        emittedActive = true
        lastUpdateMs = nowMs
        lastOverallProgress = overallProgress
        currentTrackId = track.id
        return BridgeSnapshot(
            activeCount = 1,
            completedCount = completedCount,
            totalCount = safeTotal,
            overallProgress = overallProgress,
            currentTrackTitle = track.title,
            currentTrackArtist = artist,
        )
    }

    private fun dispatchSnapshot(snapshot: BridgeSnapshot) {
        OfflineDownloadBridge.updateProgress(
            activeCount = snapshot.activeCount,
            completedCount = snapshot.completedCount,
            totalCount = snapshot.totalCount,
            overallProgress = snapshot.overallProgress,
            currentTrackTitle = snapshot.currentTrackTitle,
            currentTrackArtist = snapshot.currentTrackArtist,
            isActive = true,
        )
    }
}

/** Reconcile OS scheduling after authentication, policy or durable queue changes. */
expect fun refreshOfflineReserveBackgroundWork()
expect fun cancelOfflineReserveBackgroundWork()

/** Finite OS entry point. Restores only durable jobs and never creates UI or audio state. */
suspend fun runOfflineReserveBackgroundWork(
    expectedUid: String? = null,
    isManualDownloadActive: () -> Boolean = { false },
): OfflineReserveRunResult =
    withContext(Dispatchers.Default) {
        runOfflineReserveBackgroundWork(
            expectedUid, createTokenStorage(), createAppSettingsStorage(), createOfflineWaveStore(),
            isManualDownloadActive = isManualDownloadActive,
        )
    }

internal suspend fun runOfflineReserveBackgroundWork(
    expectedUid: String?,
    tokens: TokenStorage,
    settingsStorage: AppSettingsStorage,
    store: OfflineWaveStore,
    catalog: (String) -> OfflineReserveCatalog = ::PlatformOfflineReserveCatalog,
    createApi: (String, () -> String) -> YaMusicApi = { token, deviceId ->
        YaMusicApi(initialToken = token, deviceIdProvider = deviceId)
    },
    downloader: (suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload)? = null,
    isManualDownloadActive: () -> Boolean = { false },
): OfflineReserveRunResult {
    val session = tokens.loadSession() ?: return OfflineReserveRunResult(cancelled = true)
    val uid = session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString()
        ?: return OfflineReserveRunResult(cancelled = true)
    if (session.accessToken.isBlank() || (expectedUid != null && expectedUid != uid)) {
        return OfflineReserveRunResult(cancelled = true)
    }
    fun accountActive(): Boolean = runCatching {
        val latest = tokens.loadSession()
        latest?.accessToken == session.accessToken && latest.accountStatus?.account?.uid?.toString() == uid
    }.getOrDefault(false)
    fun networkAllowed(): Boolean = runCatching {
        !HttpClientFactory.offlineMode && !settingsStorage.load().offlineMode
    }.getOrDefault(false)
    if (!accountActive() || !networkAllowed()) return OfflineReserveRunResult(cancelled = true)
    val snapshot = store.load(uid)
    if (!snapshot.settings.autoWaveEnabled && !snapshot.settings.autoLikesEnabled) return OfflineReserveRunResult()
    if (snapshot.downloadJobs.isEmpty()) return OfflineReserveRunResult()
    if (!accountActive() || !networkAllowed()) return OfflineReserveRunResult(cancelled = true)
    val settings = settingsStorage.load().normalized()
    val api = createApi(session.accessToken, tokens::getOrCreateDeviceId)
    try {
        // The process-wide offline guard is owned by the UI/connectivity policy. A worker
        // must never turn it off while restoring its own client.
        api.quality = settings.audioQuality
        api.setLang(settings.lang)
        session.accountStatus.plus?.let { api.setHasPlus(it.hasPlus) }
        if (settings.bypass451) {
            when (settings.parsedBypass451Mode()) {
                Bypass451Mode.BuiltIn -> api.setBypass451(true)
                Bypass451Mode.Custom -> api.setApiProxy(
                    YaMusicApi.normalizeApiProxy(settings.bypass451CustomUrl) ?: YaMusicApi.BYPASS_451_PROXY_URL,
                )
            }
        }
        val limiter = DownloadSpeedLimiter()
        val bridgeReporter = OfflineReserveDownloadBridgeReporter(
            canEmitProgress = { accountActive() && networkAllowed() },
            canEmitEnd = { !isManualDownloadActive() },
        )
        val coordinator = OfflineReserveCoordinator(
            uid = uid, store = store, catalog = catalog(uid),
            isAccountActive = ::accountActive, canRun = ::networkAllowed,
            downloader = downloader ?: { track, owner ->
                val remaining = store.load(uid).downloadJobs.size
                bridgeReporter.onTrackStarted(track, remaining)
                val result = downloadOfflineReserveTrack(
                    api, uid, track, owner,
                    speedLimitKbps = { settingsStorage.load().downloadSpeedLimitKbps },
                    speedLimiter = limiter,
                    onProgress = { fraction -> bridgeReporter.onTrackProgress(track, fraction) },
                    canContinue = { accountActive() && networkAllowed() },
                )
                bridgeReporter.onTrackCompleted()
                result
            },
        )
        return try {
            coordinator.runPending()
        } finally {
            bridgeReporter.resetAndFinish()
        }
    } finally {
        api.close()
    }
}
