package com.yawave.app.offline

import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reconcile OS scheduling after authentication, policy or durable queue changes. */
expect fun refreshOfflineReserveBackgroundWork()
expect fun cancelOfflineReserveBackgroundWork()

/** Finite OS entry point. Restores only durable jobs and never creates UI or audio state. */
suspend fun runOfflineReserveBackgroundWork(
    expectedUid: String? = null,
): OfflineReserveRunResult =
    withContext(Dispatchers.Default) {
        runOfflineReserveBackgroundWork(
            expectedUid, createTokenStorage(), createAppSettingsStorage(), createOfflineWaveStore(),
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
    nowMs: () -> Long = ::currentEpochMillis,
): OfflineReserveRunResult {
    val session = tokens.loadSession() ?: return OfflineReserveRunResult(cancelled = true)
    val uid = session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString()
        ?: return OfflineReserveRunResult(cancelled = true)
    if (session.accessToken.isBlank() || (expectedUid != null && expectedUid != uid)) {
        return OfflineReserveRunResult(cancelled = true)
    }
    fun accountActive(): Boolean = runCatching {
        val latest = tokens.loadSession()
        latest?.accessToken == session.accessToken &&
            latest.accountStatus?.account?.uid?.toString() == uid
    }.getOrDefault(false)
    fun networkAllowed(): Boolean = runCatching {
        !HttpClientFactory.offlineMode && !settingsStorage.load().offlineMode
    }.getOrDefault(false)
    if (!accountActive() || !networkAllowed()) return OfflineReserveRunResult(cancelled = true)
    val snapshot = store.load(uid)
    if (!snapshot.settings.autoWaveEnabled && !snapshot.settings.autoLikesEnabled) return OfflineReserveRunResult()
    if (snapshot.downloadJobs.isEmpty()) return OfflineReserveRunResult()
    if (snapshot.apiCooldownUntilMs > nowMs()) {
        return OfflineReserveRunResult(cancelled = true, blockedUntilMs = snapshot.apiCooldownUntilMs)
    }
    if (!accountActive() || !networkAllowed()) return OfflineReserveRunResult(cancelled = true)
    var cachedPolicyAtMs = Long.MIN_VALUE
    var cachedAccountActive = true
    var cachedSettings = settingsStorage.load()
    var cachedSettingsAtMs = nowMs()
    val policyCacheTtlMs = 500L
    fun cachedAccountActiveCheck(): Boolean {
        if (!cachedAccountActive) return false
        val now = nowMs()
        if (cachedPolicyAtMs == Long.MIN_VALUE || now - cachedPolicyAtMs >= policyCacheTtlMs) {
            cachedPolicyAtMs = now
            cachedAccountActive = accountActive()
        }
        return cachedAccountActive
    }
    fun cachedSettingsCheck() = run {
        val now = nowMs()
        if (now - cachedSettingsAtMs >= policyCacheTtlMs) {
            cachedSettingsAtMs = now
            cachedSettings = runCatching { settingsStorage.load() }.getOrDefault(cachedSettings)
        }
        cachedSettings
    }
    fun cachedNetworkAllowedCheck(): Boolean =
        !HttpClientFactory.offlineMode && !cachedSettingsCheck().offlineMode
    val settings = cachedSettings.normalized()
    val api = createApi(session.accessToken, tokens::getOrCreateDeviceId)
    try {
        // The process-wide offline guard is owned by the UI/connectivity policy. A worker
        // must never turn it off while restoring its own client.
        api.quality = settings.audioQuality
        api.setLang(settings.lang)
        session.clientHeader?.takeIf { it.isNotBlank() }?.let(api::setClientHeader)
        api.setSubscriptionTier(session.resolveTruthfulSubscriptionTier())
        val persistedKind = snapshot.apiCooldownKind.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { ProtectionEventKind.valueOf(raw) }.getOrNull()
        } ?: ProtectionEventKind.None
        if (snapshot.apiCooldownUntilMs > 0L && persistedKind != ProtectionEventKind.None) {
            api.protectionGuard.restorePersistedCooldown(snapshot.apiCooldownUntilMs, persistedKind)
        }
        if (settings.bypass451) {
            when (settings.parsedBypass451Mode()) {
                Bypass451Mode.BuiltIn -> api.setBypass451(true)
                Bypass451Mode.Custom -> api.setApiProxy(
                    YaMusicApi.normalizeApiProxy(settings.bypass451CustomUrl) ?: YaMusicApi.BYPASS_451_PROXY_URL,
                )
            }
        }
        return coroutineScope {
            val persistScope = this
            api.protectionGuard.onCooldownChanged = { untilEpochMs, kind ->
                persistScope.launch {
                    try {
                        store.update(uid) { state ->
                            if (kind == ProtectionEventKind.None) {
                                state.copy(apiCooldownUntilMs = 0L, apiCooldownKind = "")
                            } else if (untilEpochMs > state.apiCooldownUntilMs) {
                                state.copy(apiCooldownUntilMs = untilEpochMs, apiCooldownKind = kind.name)
                            } else {
                                state
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                    }
                }
            }
            val limiter = DownloadSpeedLimiter()
            val coordinator = OfflineReserveCoordinator(
                uid = uid, store = store, catalog = catalog(uid),
                nowMs = nowMs,
                protectionGuard = api.protectionGuard,
                isAccountActive = ::accountActive, canRun = ::networkAllowed,
                downloader = downloader ?: { track, owner ->
                    downloadOfflineReserveTrack(
                        api, uid, track, owner,
                        speedLimitKbps = { cachedSettingsCheck().downloadSpeedLimitKbps },
                        speedLimiter = limiter,
                        onProgress = { _ -> },
                        canContinue = { cachedAccountActiveCheck() && cachedNetworkAllowedCheck() },
                        uncensoredTracks = cachedSettingsCheck().normalized().uncensoredTracks,
                    )
                },
            )
            coordinator.runPending()
        }
    } finally {
        api.protectionGuard.onCooldownChanged = null
        api.close()
    }
}
