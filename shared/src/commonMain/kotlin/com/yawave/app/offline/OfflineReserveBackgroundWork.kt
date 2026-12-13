package com.yawave.app.offline

import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    @Suppress("UNUSED_PARAMETER")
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
        val coordinator = OfflineReserveCoordinator(
            uid = uid, store = store, catalog = catalog(uid),
            isAccountActive = ::accountActive, canRun = ::networkAllowed,
            downloader = downloader ?: { track, owner ->
                downloadOfflineReserveTrack(
                    api, uid, track, owner,
                    speedLimitKbps = { settingsStorage.load().downloadSpeedLimitKbps },
                    speedLimiter = limiter,
                    onProgress = { _ -> },
                    canContinue = { accountActive() && networkAllowed() },
                    uncensoredTracks = settingsStorage.load().normalized().uncensoredTracks,
                )
            },
        )
        return coordinator.runPending()
    } finally {
        api.close()
    }
}
