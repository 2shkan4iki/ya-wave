package com.yawave.app.ui.state

import com.yawave.app.AppBuildInfo
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.PlatformDeviceVolume
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.getPlatform
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.reporting.PlayChangeReason
import com.yawave.app.network.reporting.PlayContext
import com.yawave.app.network.reporting.PlayReporter
import com.yawave.app.network.reporting.PlayReportingTransport
import com.yawave.app.network.reporting.YaMusicPlayReportingTransport
import com.yawave.app.network.tracks
import com.yawave.app.network.ynison.AdoptedRemoteQueue
import com.yawave.app.network.ynison.KtorYnisonV2Connector
import com.yawave.app.network.ynison.LocalPlaybackSnapshot
import com.yawave.app.network.ynison.YnisonAnalyticsContext
import com.yawave.app.network.ynison.YnisonConnectionState
import com.yawave.app.network.ynison.YnisonConnectionType
import com.yawave.app.network.ynison.YnisonDeviceProfile
import com.yawave.app.network.ynison.YnisonDeviceType
import com.yawave.app.network.ynison.YnisonEngineSnapshot
import com.yawave.app.network.ynison.YnisonLocalPlayerBridge
import com.yawave.app.network.ynison.YnisonPlaybackStartRequest
import com.yawave.app.network.ynison.YnisonPlayerCommand
import com.yawave.app.network.ynison.YnisonPlayerState
import com.yawave.app.network.ynison.YnisonPlayingStatus
import com.yawave.app.network.ynison.YnisonQueue
import com.yawave.app.network.ynison.YnisonQueueMapper
import com.yawave.app.network.ynison.YnisonSessionEngine
import com.yawave.app.network.ynison.YnisonSocketConnector
import com.yawave.app.network.ynison.YnisonTrackPlayable
import com.yawave.app.network.ynison.YnisonTrackRef
import com.yawave.app.network.ynison.YnisonTrackResolver
import com.yawave.app.network.ynison.YnisonTrackSource
import com.yawave.app.network.ynison.YnisonV2Codec
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CloudSyncController internal constructor(
    private val store: AppStore,
    private val enabled: Boolean,
    connector: YnisonSocketConnector? = null,
    playReportingTransport: PlayReportingTransport? = null,
    private val clockMs: () -> Long = ::currentEpochMillis,
    private val isMobileProvider: () -> Boolean = { getPlatform().isMobile },
    private val platformNameProvider: () -> String = { getPlatform().name },
    private val deviceTypeProvider: () -> YnisonDeviceType = ::defaultPlatformDeviceType,
) {
    val myDeviceId: String = YnisonV2Codec.deriveYnisonDeviceId(store.api.deviceId())

    internal val trackResolver: YnisonTrackResolver = YnisonTrackResolver()

    fun clearTrackCache() {
        trackResolver.clearCache()
    }

    internal val playReporter: PlayReporter = PlayReporter(
        transport = playReportingTransport ?: YaMusicPlayReportingTransport(store.api),
        scope = store.scope,
        protectionGuard = store.api.protectionGuard,
        clockMs = clockMs,
        isOffline = {
            val st = store._state.value
            st.offlineMode || !st.networkAvailable || st.wave.playbackMode == WavePlaybackMode.Offline
        },
        isEnabled = { enabled && store._state.value.cloudSyncReportPlays },
        isSafeMode = { store.api.protectionGuard.state.value.tier.isRestrictedSafeMode },
    )

    internal val engine: YnisonSessionEngine? = if (enabled) {
        YnisonSessionEngine(
            connector = connector ?: KtorYnisonV2Connector(
                protectionGuard = store.api.protectionGuard,
                clock = clockMs,
            ),
            bridge = LocalPlayerBridgeImpl(),
            scope = store.scope,
            protectionGuard = store.api.protectionGuard,
            clockMs = clockMs,
            isSafeMode = { store.api.protectionGuard.state.value.tier.isRestrictedSafeMode },
        )
    } else {
        null
    }

    val isRemoteControlling: Boolean
        get() = store._state.value.cloudSync.isRemoteControlling && !isLocalTakeoverPending()

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var isAppForeground: Boolean = true

    @Volatile
    private var pendingLocalTakeoverUntilMs: Long = 0L

    private fun isLocalTakeoverPending(nowMs: Long = clockMs()): Boolean {
        val until = pendingLocalTakeoverUntilMs
        return until > 0L && nowMs < until
    }

    private fun currentPositionMs(): Long =
        (store.playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L)

    private var engineRunning: Boolean = false
    private var snapshotObserverJob: Job? = null
    private var backgroundDisconnectJob: Job? = null
    private var remoteHydrationJob: Job? = null
    private var remoteInterpolationJob: Job? = null

    private var handledInitialFullState: Boolean = false
    private var lastRemoteQueueKey: String = ""
    private var lastAppliedConnectionType: YnisonConnectionType? = null
    private var lastAppliedDeviceTitle: String = ""
    @Volatile
    private var simultaneousPlaybackEnabled: Boolean = false
    private var mirroredTrackId: String? = null

    val isSimultaneousMirroring: Boolean
        get() = simultaneousPlaybackEnabled && isRemoteControlling && !store.syncRoomController.isActiveGuest

    init {
        refreshStaticUiState()
        updatePlayReporterSuppression()
    }

    fun defaultDeviceTitle(): String {
        val raw = platformNameProvider().trim()
        val label = when {
            raw.startsWith("Java", ignoreCase = true) -> "Desktop"
            raw.startsWith("Android", ignoreCase = true) -> "Android"
            raw.startsWith("iOS", ignoreCase = true) -> "iOS"
            raw.isNotEmpty() -> raw
            else -> "Desktop"
        }
        return "YaWave ($label)"
    }

    fun effectiveDeviceTitle(): String =
        store._state.value.cloudSyncDeviceName.trim().ifBlank { defaultDeviceTitle() }

    internal fun startIfAllowed() {
        refreshStaticUiState()
        updatePlayReporterSuppression()
        if (shouldRunEngine() && !engineRunning && (isAppForeground || isLocallyPlaying())) {
            startEngine()
        }
    }

    fun setAppForeground(foreground: Boolean) {
        if (released || isAppForeground == foreground) return
        isAppForeground = foreground

        if (!foreground) {
            if (!isSimultaneousMirroring) {
                stopRemoteInterpolation()
            }
            if (enabled && engineRunning && !isLocallyPlaying()) {
                store.scope.launch {
                    engine?.setMuteEventsIfPassive(true)
                }
                scheduleBackgroundGraceDisconnect()
            }
            return
        }

        cancelBackgroundGraceDisconnect()
        if (!enabled) return
        if (shouldRunEngine()) {
            if (!engineRunning) {
                startEngine()
            } else {
                store.scope.launch {
                    engine?.setMuteEventsIfPassive(false)
                }
            }
        }
        val snap = engine?.snapshot?.value
        if (snap != null && isRemoteControlling && snap.remoteState != null) {
            updateRemoteInterpolation(snap)
        }
    }

    fun transferPlaybackTo(deviceId: String) {
        if (!enabled || released || deviceId.isBlank()) return
        pendingLocalTakeoverUntilMs = 0L
        playReporter.onInterrupted(currentPositionMs())
        store.scope.launch {
            playReporter.flushNow()
            playReporter.setSuppressed(true)
            engine?.transferPlaybackTo(deviceId)
        }
    }

    fun takeOverPlaybackHere() {
        if (!enabled || released) return
        if (simultaneousPlaybackEnabled) {
            simultaneousPlaybackEnabled = false
            mirroredTrackId = null
            store._state.update { st ->
                st.copy(cloudSync = st.cloudSync.copy(simultaneousPlaybackEnabled = false))
            }
        }
        val localSnapshot = if (isRemoteControlling) null else buildLocalPlaybackSnapshot()
        store.scope.launch {
            engine?.requestLocalTakeover(localSnapshot)
        }
    }

    fun setDeviceVolume(deviceId: String, volume: Float) {
        if (!enabled || released || deviceId.isBlank()) return
        val clamped = volume.coerceIn(0f, 1f)
        store._state.update { st ->
            val cs = st.cloudSync
            val updatedDevices = cs.devices.map { dev ->
                if (dev.id == deviceId) dev.copy(volume = clamped) else dev
            }
            val updatedActive = cs.activeDevice?.let { act ->
                if (act.id == deviceId) act.copy(volume = clamped) else act
            }
            st.copy(
                cloudSync = cs.copy(
                    devices = updatedDevices,
                    activeDevice = updatedActive,
                ),
            )
        }
        store.scope.launch {
            engine?.setRemoteDeviceVolume(deviceId, clamped.toDouble())
        }
    }

    fun setSimultaneousPlayback(enabled: Boolean) {
        if (released || simultaneousPlaybackEnabled == enabled) return
        simultaneousPlaybackEnabled = enabled
        store._state.update { st ->
            st.copy(cloudSync = st.cloudSync.copy(simultaneousPlaybackEnabled = enabled))
        }
        if (enabled) {
            val snap = engine?.snapshot?.value
            val remote = snap?.remoteState
            if (snap != null && isRemoteControlling && remote != null && !store.syncRoomController.isActiveGuest) {
                mirrorRemotePlaybackToLocalAudio(snap, remote)
                updateRemoteInterpolation(snap)
            }
        } else {
            stopSimultaneousMirroring(pauseLocal = isRemoteControlling)
        }
    }

    fun toggleSimultaneousPlayback() {
        setSimultaneousPlayback(!simultaneousPlaybackEnabled)
    }

    private fun stopSimultaneousMirroring(pauseLocal: Boolean) {
        mirroredTrackId = null
        val normalSpeed = store._state.value.player.playbackSpeed.coerceIn(0.5f, 2.0f)
        store.audioPlayer?.setPlaybackRate(normalSpeed)
        if (pauseLocal) {
            store.pauseMirroredCloudAudio()
        }
    }

    fun reconnectNow() {
        if (!enabled || released) return
        cancelBackgroundGraceDisconnect()
        if (!shouldRunEngine()) return
        if (!engineRunning) {
            startEngine()
        } else {
            engine?.reconnectNow()
        }
    }

    fun sendRemoteCommand(command: YnisonPlayerCommand) {
        if (!enabled || released) return
        store.scope.launch {
            engine?.sendRemoteCommand(command)
        }
    }

    internal fun onLocalPlaybackInitiated() {
        cancelBackgroundGraceDisconnect()
        val st = store._state.value
        if (enabled && !released && !st.player.trailerMode) {
            if (simultaneousPlaybackEnabled) {
                simultaneousPlaybackEnabled = false
                mirroredTrackId = null
                store._state.update { cur ->
                    cur.copy(cloudSync = cur.cloudSync.copy(simultaneousPlaybackEnabled = false))
                }
            }
            pendingLocalTakeoverUntilMs = clockMs() + YnisonSessionEngine.TAKEOVER_TIMEOUT_MS
            stopRemoteInterpolation()
            remoteHydrationJob?.cancel()
            remoteHydrationJob = null
            lastRemoteQueueKey = ""
        }
        updatePlayReporterSuppression()
        if (!enabled || released) return
        if (st.player.trailerMode) return
        if (!engineRunning && shouldRunEngine()) {
            startEngine()
        }
        store.scope.launch {
            engine?.requestLocalTakeover(buildLocalPlaybackSnapshot())
        }
    }

    internal fun onLocalStateChanged() {
        updatePlayReporterSuppression()
        if (!enabled || released) return
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        if (isLocallyPlaying()) {
            cancelBackgroundGraceDisconnect()
        }
        val snapshot = buildLocalPlaybackSnapshot()
        store.scope.launch {
            engine?.publishLocalState(snapshot)
        }
    }

    internal fun onLocalPlaybackStatusChanged(
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        speed: Double,
    ) {
        updatePlayReporterSuppression()
        val st = store._state.value
        if (!st.player.trailerMode && !isRemoteControlling) {
            playReporter.onPausedChanged(paused = !isPlaying, positionMs = positionMs)
        }
        if (isPlaying) {
            cancelBackgroundGraceDisconnect()
            if (enabled && !engineRunning && shouldRunEngine()) {
                startEngine()
            }
        } else if (!isAppForeground && enabled && engineRunning) {
            store.scope.launch {
                engine?.setMuteEventsIfPassive(true)
            }
            scheduleBackgroundGraceDisconnect()
        }
        if (!enabled || released || st.player.trailerMode || isRemoteControlling) return
        store.scope.launch {
            engine?.publishLocalPlayingStatus(
                YnisonPlayingStatus(
                    progressMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    paused = !isPlaying,
                    playbackSpeed = speed,
                ),
            )
        }
    }

    internal fun onLocalOptionsChanged() {
        if (!enabled || released) return
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        val p = st.player
        if (p.queue.size > YnisonV2Codec.WINDOW_LIMIT) {
            onLocalStateChanged()
            return
        }
        val shuffleOrder = if (p.shuffle && store.shuffleOrder.size == p.queue.size) {
            store.shuffleOrder.toList()
        } else {
            null
        }
        store.scope.launch {
            engine?.publishLocalOptions(
                repeatMode = p.repeatMode,
                shuffleOrder = shuffleOrder,
                windowSize = p.queue.size,
            )
        }
    }

    internal fun onLocalProgressTick(
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        speed: Double,
    ) {
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        playReporter.onProgress(
            positionMs = positionMs,
            durationMs = durationMs,
            paused = !isPlaying,
            speed = speed,
        )
        if (!enabled || released) return
        val eng = engine
        if (!engineRunning || eng == null) return
        store.scope.launch {
            eng.reportLocalProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                paused = !isPlaying,
                speed = speed,
            )
        }
    }

    internal fun onLocalVolumeChanged(volume: Float, muted: Boolean) {
        if (!enabled || released) return
        val effective = if (muted) 0.0 else volume.coerceIn(0f, 1f).toDouble()
        store.scope.launch {
            engine?.reportLocalVolume(effective)
        }
    }

    internal fun onLocalTrackStarted(
        track: Track,
        positionMs: Long = 0L,
        isPlaying: Boolean = true,
        speed: Double = store._state.value.player.playbackSpeed.toDouble(),
        isRepeated: Boolean = false,
        fromCache: Boolean = false,
    ) {
        updatePlayReporterSuppression()
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        val p = st.player
        val context = PlayContext.fromSourceTarget(
            sourceTarget = p.sourceTarget,
            isWaveQueue = p.isWaveQueue,
            waveSessionId = store.activeWaveSessionId,
            waveStation = store.activeWaveStation,
            isLivePlayableIndex = p.isWaveQueue,
        )
        playReporter.onTrackStarted(
            track = track,
            positionMs = positionMs,
            paused = !isPlaying,
            speed = speed,
            context = context,
            isRepeated = isRepeated,
            fromCache = fromCache,
        )
    }

    internal fun onLocalTrackEnded(reason: PlayChangeReason, positionMs: Long) {
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        playReporter.onTrackEnded(reason = reason, positionMs = positionMs)
    }

    internal fun onLocalWaveQueueExtended() {
        if (!enabled || released) return
        val st = store._state.value
        if (st.player.trailerMode || isRemoteControlling) return
        val snapshot = buildLocalPlaybackSnapshot()
        store.scope.launch {
            engine?.publishLocalState(snapshot)
        }
    }

    internal fun onSettingsChanged() {
        refreshStaticUiState()
        updatePlayReporterSuppression()
        if (!enabled || released) return

        if (!shouldRunEngine()) {
            if (engineRunning) {
                stopEngine(releaseActivityIfActive = true)
            }
            return
        }

        if (!engineRunning) {
            if (isAppForeground || isLocallyPlaying()) {
                startEngine()
            }
            return
        }

        val desiredType = currentConnectionType()
        if (desiredType != lastAppliedConnectionType) {
            lastAppliedConnectionType = desiredType
            store.scope.launch {
                engine?.setConnectionType(desiredType)
            }
        }

        val desiredTitle = effectiveDeviceTitle()
        if (desiredTitle != lastAppliedDeviceTitle) {
            lastAppliedDeviceTitle = desiredTitle
            engine?.reconnectNow()
        }
    }

    internal fun onAuthStateChanged(authenticated: Boolean) {
        if (!authenticated) {
            pendingLocalTakeoverUntilMs = 0L
            playReporter.resetAndClear()
        }
        updatePlayReporterSuppression()
        if (!enabled || released) return
        if (!authenticated) {
            if (engineRunning) {
                stopEngine(releaseActivityIfActive = true)
            }
        } else if (shouldRunEngine() && !engineRunning && (isAppForeground || isLocallyPlaying())) {
            startEngine()
        }
    }

    internal fun onNetworkOrOfflineChanged() {
        updatePlayReporterSuppression()
        if (!enabled || released) return
        if (!shouldRunEngine()) {
            if (engineRunning) {
                stopEngine(releaseActivityIfActive = false)
            }
        } else if (!engineRunning && (isAppForeground || isLocallyPlaying())) {
            startEngine()
        }
    }

    internal fun onSyncRoomStateChanged() {
        updatePlayReporterSuppression()
        if (!enabled || released) return
        if (store.syncRoomController.isActiveHost || store.syncRoomController.isActiveGuest) {
            if (engineRunning) {
                stopEngine(releaseActivityIfActive = false)
            }
        } else if (shouldRunEngine() && !engineRunning && (isAppForeground || isLocallyPlaying())) {
            startEngine()
        }
    }

    internal fun release(releaseActivity: Boolean = true) {
        if (released) return
        released = true
        pendingLocalTakeoverUntilMs = 0L
        cancelBackgroundGraceDisconnect()
        stopRemoteInterpolation()
        remoteHydrationJob?.cancel()
        remoteHydrationJob = null
        snapshotObserverJob?.cancel()
        snapshotObserverJob = null
        playReporter.onInterrupted(currentPositionMs())
        if (PlatformDeviceVolume.controlsSystemVolume) {
            PlatformDeviceVolume.stopObserving()
        }
        stopSimultaneousMirroring(pauseLocal = mirroredTrackId != null)
        engineRunning = false
        engine?.stop(releaseActivityIfActive = releaseActivity)
    }

    // ---------- Internal coordination ----------

    private fun shouldRunEngine(): Boolean {
        if (!enabled || released) return false
        val st = store._state.value
        if (!st.cloudSyncEnabled) return false
        if (st.offlineMode || !st.networkAvailable) return false
        if (st.wave.playbackMode == WavePlaybackMode.Offline) return false
        if (store.syncRoomController.isActiveHost || store.syncRoomController.isActiveGuest) return false
        if (store.api.token.isBlank()) return false
        return true
    }

    private fun isLocallyPlaying(): Boolean {
        val st = store._state.value
        return (st.player.isPlaying && !isRemoteControlling) ||
            (isSimultaneousMirroring && st.player.isPlaying)
    }

    private fun updatePlayReporterSuppression() {
        val st = store._state.value
        val suppressed = !enabled ||
            released ||
            !st.cloudSyncReportPlays ||
            isRemoteControlling ||
            store.syncRoomController.isActiveGuest ||
            st.player.trailerMode ||
            st.offlineMode ||
            !st.networkAvailable ||
            st.wave.playbackMode == WavePlaybackMode.Offline
        playReporter.setSuppressed(suppressed)
    }

    private fun currentConnectionType(): YnisonConnectionType =
        if (store._state.value.cloudSyncPrivateGroup) {
            YnisonConnectionType.PRIVATE_GROUP
        } else {
            YnisonConnectionType.STANDARD
        }

    private fun buildDeviceProfile(): YnisonDeviceProfile = YnisonDeviceProfile(
        deviceId = myDeviceId,
        title = effectiveDeviceTitle(),
        type = deviceTypeProvider(),
        appVersion = AppBuildInfo.VERSION_NAME,
        connectionType = currentConnectionType(),
    )

    private fun currentLocalVolume(): Double {
        if (PlatformDeviceVolume.controlsSystemVolume) {
            PlatformDeviceVolume.getVolume()?.let { return it.coerceIn(0f, 1f).toDouble() }
        }
        val p = store._state.value.player
        return if (p.muted) 0.0 else p.volume.coerceIn(0f, 1f).toDouble()
    }

    internal fun buildLocalPlaybackSnapshot(): LocalPlaybackSnapshot {
        val st = store._state.value
        val p = st.player
        val currentTrack = p.currentTrack
        val durationMs = currentTrack?.durationMs?.coerceAtLeast(0L) ?: 0L
        val positionMs = (store.playbackPositionSec.value * 1000f).toLong().coerceAtLeast(0L)
        val shuffleOrder = if (p.shuffle && store.shuffleOrder.size == p.queue.size) {
            store.shuffleOrder.toList()
        } else {
            emptyList()
        }
        return LocalPlaybackSnapshot(
            queue = if (p.trailerMode) emptyList() else p.queue,
            index = p.index,
            isPlaying = p.isPlaying && !p.trailerMode,
            positionMs = positionMs,
            durationMs = durationMs,
            playbackSpeed = p.playbackSpeed.toDouble(),
            shuffle = p.shuffle,
            shuffleOrder = shuffleOrder,
            repeatMode = p.repeatMode,
            sourceTarget = p.sourceTarget,
            isWaveQueue = p.isWaveQueue,
            activeWaveSessionId = store.activeWaveSessionId,
            activeWaveStation = store.activeWaveStation,
            nextRecommendedTrack = store.waveController.nextRecommendedTrackForSync(),
            isOfflineWave = st.wave.playbackMode == WavePlaybackMode.Offline,
        )
    }

    private fun startEngine() {
        val eng = engine ?: return
        cancelBackgroundGraceDisconnect()
        engineRunning = true
        lastAppliedConnectionType = currentConnectionType()
        lastAppliedDeviceTitle = effectiveDeviceTitle()

        if (snapshotObserverJob?.isActive != true) {
            snapshotObserverJob = store.scope.launch {
                eng.snapshot.collect(::onEngineSnapshot)
            }
        }

        eng.start(
            tokenProvider = { store.api.token.takeIf { it.isNotBlank() } },
            profileProvider = ::buildDeviceProfile,
            initialLocalProvider = ::buildLocalPlaybackSnapshot,
            initialVolumeProvider = ::currentLocalVolume,
        )
        if (PlatformDeviceVolume.controlsSystemVolume) {
            PlatformDeviceVolume.startObserving { vol ->
                val clamped = vol.coerceIn(0f, 1f)
                onLocalVolumeChanged(clamped, clamped <= 0.001f)
            }
        }
    }

    private fun stopEngine(releaseActivityIfActive: Boolean) {
        pendingLocalTakeoverUntilMs = 0L
        cancelBackgroundGraceDisconnect()
        stopRemoteInterpolation()
        stopSimultaneousMirroring(pauseLocal = mirroredTrackId != null)
        if (PlatformDeviceVolume.controlsSystemVolume) {
            PlatformDeviceVolume.stopObserving()
        }
        remoteHydrationJob?.cancel()
        remoteHydrationJob = null
        lastRemoteQueueKey = ""
        engineRunning = false
        engine?.stop(releaseActivityIfActive = releaseActivityIfActive)
        store._state.update { st ->
            st.copy(
                cloudSync = st.cloudSync.copy(
                    enabled = st.cloudSyncEnabled,
                    connectionState = CloudSyncConnectionState.Disconnected,
                    mode = if (st.cloudSyncPrivateGroup) CloudSyncMode.PrivateGroup else CloudSyncMode.Standard,
                    myDeviceId = myDeviceId,
                    myDeviceTitle = effectiveDeviceTitle(),
                    activeDevice = null,
                    devices = emptyList(),
                    v1IncompatibleActiveDevice = false,
                    protectionRetryAtMs = null,
                    simultaneousPlaybackEnabled = simultaneousPlaybackEnabled,
                ),
            )
        }
        updatePlayReporterSuppression()
    }

    private fun refreshStaticUiState() {
        store._state.update { st ->
            st.copy(
                cloudSync = st.cloudSync.copy(
                    enabled = st.cloudSyncEnabled,
                    mode = if (st.cloudSyncPrivateGroup) CloudSyncMode.PrivateGroup else CloudSyncMode.Standard,
                    myDeviceId = myDeviceId,
                    myDeviceTitle = effectiveDeviceTitle(),
                    simultaneousPlaybackEnabled = simultaneousPlaybackEnabled,
                ),
            )
        }
    }

    private fun scheduleBackgroundGraceDisconnect() {
        if (backgroundDisconnectJob?.isActive == true) return
        val graceMs = if (isMobileProvider()) MOBILE_BACKGROUND_GRACE_MS else DESKTOP_BACKGROUND_GRACE_MS
        backgroundDisconnectJob = store.scope.launch {
            delay(graceMs)
            if (!released && !isAppForeground && !isLocallyPlaying() && engineRunning) {
                stopEngine(releaseActivityIfActive = false)
            }
        }
    }

    private fun cancelBackgroundGraceDisconnect() {
        backgroundDisconnectJob?.cancel()
        backgroundDisconnectJob = null
    }

    private fun onEngineSnapshot(snap: YnisonEngineSnapshot) {
        if (released) return
        val st = store._state.value
        val mappedDevices = snap.devices.map { d ->
            val id = d.info.deviceId
            CloudSyncDeviceUi(
                id = id,
                title = d.info.title.ifBlank { d.info.appName.ifBlank { id } },
                type = d.info.type,
                appName = d.info.appName,
                isActive = id == snap.activeDeviceId,
                isSelf = id == myDeviceId,
                isOffline = d.isOffline,
                volume = d.volume.toFloat().coerceIn(0f, 1f),
                canBePlayer = d.capabilities.canBePlayer,
                canBeVolumeControlled = d.capabilities.canBeVolumeControlled,
            )
        }
        if (snap.isActive) {
            pendingLocalTakeoverUntilMs = 0L
            if (simultaneousPlaybackEnabled) {
                simultaneousPlaybackEnabled = false
            }
            if (mirroredTrackId != null) {
                stopSimultaneousMirroring(pauseLocal = false)
            }
        }

        val activeDevice = mappedDevices.firstOrNull { it.isActive }
        val nextCloudSync = CloudSyncUiState(
            enabled = st.cloudSyncEnabled,
            connectionState = snap.connectionState.toUiState(),
            mode = if (snap.connectionType == YnisonConnectionType.PRIVATE_GROUP) {
                CloudSyncMode.PrivateGroup
            } else {
                CloudSyncMode.Standard
            },
            myDeviceId = snap.myDeviceId.ifBlank { myDeviceId },
            myDeviceTitle = effectiveDeviceTitle(),
            activeDevice = activeDevice,
            devices = mappedDevices,
            v1IncompatibleActiveDevice = snap.v1IncompatibleActiveDevice,
            lastErrorMessage = snap.lastErrorMessage,
            protectionRetryAtMs = snap.protectionRetryAtMs,
            simultaneousPlaybackEnabled = simultaneousPlaybackEnabled,
        )

        store._state.update { if (it.cloudSync == nextCloudSync) it else it.copy(cloudSync = nextCloudSync) }
        updatePlayReporterSuppression()

        val remoteState = snap.remoteState
        if (nextCloudSync.isRemoteControlling && !isLocalTakeoverPending() && remoteState != null) {
            handledInitialFullState = true
            projectRemoteSnapshot(snap, remoteState)
            if (simultaneousPlaybackEnabled && !store.syncRoomController.isActiveGuest) {
                mirrorRemotePlaybackToLocalAudio(snap, remoteState)
            }
            updateRemoteInterpolation(snap)
            return
        }

        if (mirroredTrackId != null) {
            stopSimultaneousMirroring(pauseLocal = !snap.isActive && !isLocalTakeoverPending())
        }
        stopRemoteInterpolation()
        lastRemoteQueueKey = ""

        if (!handledInitialFullState &&
            snap.connectionState == YnisonConnectionState.Connected &&
            remoteState != null
        ) {
            handledInitialFullState = true
            if (snap.activeDeviceId == null && !snap.isActive) {
                val remoteTs = snap.remoteVersion?.actionTimestampMs ?: 0L
                if (store.canRestoreInitialStateFromCloud(remoteTs)) {
                    hydrateAndRestoreInitialState(remoteState, remoteTs)
                }
            }
        }
    }

    private fun projectRemoteSnapshot(
        snap: YnisonEngineSnapshot,
        remoteState: YnisonPlayerState,
    ) {
        val adopted = YnisonQueueMapper.fromYnisonState(remoteState) ?: return
        val status = remoteState.playingStatus
        val speed = status.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)
        val posMs = computeExtrapolatedPositionMs(
            progressMs = status.progressMs,
            durationMs = status.durationMs,
            paused = status.paused,
            speed = speed.toDouble(),
            receivedAtMs = snap.remoteStateReceivedAtMs,
        )

        val priorLocalQueue = store._state.value.player.queue
        val localById = priorLocalQueue.associateBy { it.id }
        val quickTracks = adopted.trackRefs.mapIndexed { idx, playable ->
            localById[playable.track.id]
                ?: trackResolver.getCached(playable.track.id)
                ?: trackResolver.placeholderTrack(
                    playable = playable,
                    fallbackMeta = if (idx == adopted.currentIndex) adopted.fallbackMeta else null,
                    durationMs = if (idx == adopted.currentIndex) status.durationMs else 0L,
                )
        }

        val waveStation = adopted.waveSeeds.joinToString(",").ifBlank { WAVE }
        val (sourceHeader, sourceTitle) = resolveSourceLabels(adopted, quickTracks.getOrNull(adopted.currentIndex))

        store.projectRemoteCloudState(
            queue = quickTracks,
            index = adopted.currentIndex,
            isPlaying = !status.paused,
            positionSec = posMs / 1000f,
            playbackSpeed = speed,
            repeatMode = adopted.repeatMode,
            shuffle = adopted.shuffleEnabled,
            isWaveQueue = adopted.isWaveQueue,
            sourceTitle = sourceTitle,
            sourceHeader = sourceHeader,
            sourceTarget = adopted.sourceTarget,
            waveSessionId = adopted.waveSessionId,
            waveStation = if (adopted.isWaveQueue) waveStation else "",
        )

        val queueKey = buildQueueKey(adopted)
        if (queueKey != lastRemoteQueueKey) {
            lastRemoteQueueKey = queueKey
            remoteHydrationJob?.cancel()
            remoteHydrationJob = store.scope.launch {
                val hydrated = resolveRemotePlayables(
                    playables = adopted.trackRefs,
                    currentIndex = adopted.currentIndex,
                    fallbackMeta = adopted.fallbackMeta,
                    currentDurationMs = status.durationMs,
                    localQueue = priorLocalQueue,
                )
                if (!isActive || released || !isRemoteControlling || lastRemoteQueueKey != queueKey) {
                    return@launch
                }
                val latestSnap = engine?.snapshot?.value ?: snap
                val latestRemote = latestSnap.remoteState ?: remoteState
                val latestAdopted = YnisonQueueMapper.fromYnisonState(latestRemote) ?: adopted
                val latestStatus = latestRemote.playingStatus
                val latestSpeed = latestStatus.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)
                val latestPosMs = computeExtrapolatedPositionMs(
                    progressMs = latestStatus.progressMs,
                    durationMs = latestStatus.durationMs,
                    paused = latestStatus.paused,
                    speed = latestSpeed.toDouble(),
                    receivedAtMs = latestSnap.remoteStateReceivedAtMs,
                )
                val (hydratedHeader, hydratedTitle) = resolveSourceLabels(
                    latestAdopted,
                    hydrated.getOrNull(latestAdopted.currentIndex),
                )
                store.projectRemoteCloudState(
                    queue = hydrated,
                    index = latestAdopted.currentIndex,
                    isPlaying = !latestStatus.paused,
                    positionSec = latestPosMs / 1000f,
                    playbackSpeed = latestSpeed,
                    repeatMode = latestAdopted.repeatMode,
                    shuffle = latestAdopted.shuffleEnabled,
                    isWaveQueue = latestAdopted.isWaveQueue,
                    sourceTitle = hydratedTitle,
                    sourceHeader = hydratedHeader,
                    sourceTarget = latestAdopted.sourceTarget,
                    waveSessionId = latestAdopted.waveSessionId,
                    waveStation = if (latestAdopted.isWaveQueue) waveStation else "",
                )
                if (simultaneousPlaybackEnabled && !store.syncRoomController.isActiveGuest) {
                    mirrorRemotePlaybackToLocalAudio(latestSnap, latestRemote)
                }
            }
        }
    }

    private fun mirrorRemotePlaybackToLocalAudio(
        snap: YnisonEngineSnapshot,
        remoteState: YnisonPlayerState,
    ) {
        if (!simultaneousPlaybackEnabled || !isRemoteControlling || store.syncRoomController.isActiveGuest) return
        val audio = store.audioPlayer ?: return
        val track = store._state.value.player.currentTrack ?: return
        val status = remoteState.playingStatus
        val speed = status.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)
        val paused = status.paused
        val expectedSec = computeExtrapolatedPositionMs(
            progressMs = status.progressMs,
            durationMs = status.durationMs,
            paused = paused,
            speed = speed.toDouble(),
            receivedAtMs = snap.remoteStateReceivedAtMs,
        ) / 1000f

        val audioState = audio.state.value
        val previousMirrored = mirroredTrackId
        val loadInFlight = previousMirrored == track.id && store.isMirroredLoadInFlight(track.id)
        val needsLoad = previousMirrored != track.id ||
            (audioState.status == PlaybackStatus.Idle && !loadInFlight) ||
            audioState.status == PlaybackStatus.Error
        if (needsLoad) {
            val st = store._state.value
            val mirrorCrossfadeSec = if (previousMirrored != null && previousMirrored != track.id && !paused) {
                when {
                    st.djMix && st.djSettings.engineVersion == DjEngineVersion.V2 && st.djSettings.mixOnManualSkip ->
                        st.djSettings.sanitized().manualSkipDurationSec
                    !st.djMix && st.crossfade -> st.crossfadeSecs.toFloat().coerceIn(1f, 3f)
                    else -> 0f
                }
            } else {
                0f
            }
            mirroredTrackId = track.id
            store.playMirroredCloudTrack(
                track = track,
                startPositionSec = expectedSec,
                autoPlay = !paused,
                playbackSpeed = speed,
                crossfadeSec = mirrorCrossfadeSec,
            )
            return
        }
        if (loadInFlight) return

        if (paused && audioState.status == PlaybackStatus.Playing) {
            audio.pause()
            audio.setPlaybackRate(speed)
            return
        }
        if (!paused && audioState.status == PlaybackStatus.Paused) {
            audio.play()
        }
        if (!paused) {
            applySimultaneousDriftCorrection(
                localPosSec = audioState.positionSec,
                expectedSec = expectedSec,
                baseSpeed = speed,
            )
        }
    }

    private fun applySimultaneousDriftCorrection(
        localPosSec: Float,
        expectedSec: Float,
        baseSpeed: Float,
    ) {
        val audio = store.audioPlayer ?: return
        if (audio.state.value.status != PlaybackStatus.Playing) return
        if (store.isCrossfadeActive()) return
        when (val action = computeSimultaneousDriftAction(localPosSec, expectedSec, baseSpeed)) {
            is SimultaneousDriftAction.Seek -> {
                audio.seekTo(action.targetSec)
                audio.setPlaybackRate(action.resetSpeed)
            }
            is SimultaneousDriftAction.NudgeRate -> {
                audio.setPlaybackRate(action.playbackRate)
            }
            is SimultaneousDriftAction.HoldRate -> {
                audio.setPlaybackRate(action.playbackRate)
            }
        }
    }

    private fun hydrateAndRestoreInitialState(
        remoteState: YnisonPlayerState,
        remoteTs: Long,
    ) {
        val adopted = YnisonQueueMapper.fromYnisonState(remoteState) ?: return
        val status = remoteState.playingStatus
        remoteHydrationJob?.cancel()
        remoteHydrationJob = store.scope.launch {
            val hydrated = resolveRemotePlayables(
                playables = adopted.trackRefs,
                currentIndex = adopted.currentIndex,
                fallbackMeta = adopted.fallbackMeta,
                currentDurationMs = status.durationMs,
            )
            if (!isActive || released || !store.canRestoreInitialStateFromCloud(remoteTs)) {
                return@launch
            }
            val nextRecommended = adopted.nextRecommended?.let { rec ->
                resolveRemotePlayables(listOf(rec), 0, null, 0L).firstOrNull()
            }
            store.applyCloudRestoredQueue(
                tracks = hydrated,
                adopted = adopted,
                nextRecommended = nextRecommended,
                positionMs = status.progressMs,
                speed = status.playbackSpeed,
                remoteTimestampMs = remoteTs,
            )
        }
    }

    private fun updateRemoteInterpolation(snap: YnisonEngineSnapshot) {
        val status = snap.remoteState?.playingStatus
        val shouldTick = isRemoteControlling &&
            (isAppForeground || simultaneousPlaybackEnabled) &&
            status != null &&
            !status.paused &&
            status.durationMs > 0L

        if (!shouldTick) {
            stopRemoteInterpolation()
            return
        }

        if (remoteInterpolationJob?.isActive == true) return
        remoteInterpolationJob = store.scope.launch {
            while (isActive && !released && (isAppForeground || simultaneousPlaybackEnabled) && isRemoteControlling) {
                delay(REMOTE_INTERPOLATION_INTERVAL_MS)
                val latest = engine?.snapshot?.value ?: break
                val latestStatus = latest.remoteState?.playingStatus ?: break
                if (latestStatus.paused || latestStatus.durationMs <= 0L) break
                val speed = latestStatus.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)
                val posMs = computeExtrapolatedPositionMs(
                    progressMs = latestStatus.progressMs,
                    durationMs = latestStatus.durationMs,
                    paused = false,
                    speed = speed.toDouble(),
                    receivedAtMs = latest.remoteStateReceivedAtMs,
                )
                val expectedSec = posMs / 1000f
                store.updatePlaybackPositionFromCloudSync(
                    positionSec = expectedSec,
                    playbackRate = speed,
                    isPlaying = true,
                )
                if (simultaneousPlaybackEnabled && !store.syncRoomController.isActiveGuest) {
                    val localPos = store.audioPlayer?.state?.value?.positionSec
                    if (localPos != null && localPos >= 0f) {
                        applySimultaneousDriftCorrection(
                            localPosSec = localPos,
                            expectedSec = expectedSec,
                            baseSpeed = speed,
                        )
                    }
                }
            }
        }
    }

    private fun stopRemoteInterpolation() {
        remoteInterpolationJob?.cancel()
        remoteInterpolationJob = null
    }

    private fun computeExtrapolatedPositionMs(
        progressMs: Long,
        durationMs: Long,
        paused: Boolean,
        speed: Double,
        receivedAtMs: Long,
    ): Long {
        val base = progressMs.coerceAtLeast(0L)
        val raw = if (paused || receivedAtMs <= 0L) {
            base
        } else {
            val elapsed = (clockMs() - receivedAtMs).coerceAtLeast(0L)
            base + (elapsed * speed).toLong()
        }
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
    }

    private suspend fun resolveRemotePlayables(
        playables: List<YnisonTrackPlayable>,
        currentIndex: Int,
        fallbackMeta: com.yawave.app.network.ynison.YnisonFallbackMeta?,
        currentDurationMs: Long,
        localQueue: List<Track> = store._state.value.player.queue,
    ): List<Track> {
        val downloadedById = store._state.value.downloadedTracks.associateBy { it.id }
        val safeMode = store.api.protectionGuard.state.value.tier.isRestrictedSafeMode
        return trackResolver.resolveTracks(
            playables = playables,
            currentIndex = currentIndex,
            localQueue = localQueue,
            offlineLookup = { ids ->
                buildMap {
                    for (id in ids) {
                        downloadedById[id]?.let { put(id, it) }
                    }
                }
            },
            fetchBatch = { ids ->
                try {
                    store.api.tracks(ids).getOrNull().orEmpty()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
            },
            safeMode = safeMode,
            fallbackMeta = fallbackMeta,
            currentDurationMs = currentDurationMs,
        )
    }

    private fun buildQueueKey(adopted: AdoptedRemoteQueue): String = buildString {
        append(adopted.waveSessionId)
        append('|')
        append(adopted.sourceTarget)
        append('|')
        for (item in adopted.trackRefs) {
            append(item.track.id)
            append(',')
        }
    }

    private fun resolveSourceLabels(
        adopted: AdoptedRemoteQueue,
        currentTrack: Track?,
    ): Pair<String, String> {
        val strings = store.strings
        val target = adopted.sourceTarget.trim()
        return when {
            adopted.isWaveQueue || target.startsWith("station:") -> {
                strings.myWave to strings.myWave
            }
            target == "likes" -> strings.playlist to strings.likesTitle
            target.startsWith("album:") -> strings.album to (currentTrack?.albumTitle.orEmpty())
            target.startsWith("artist:") -> strings.artist to (currentTrack?.artists.orEmpty())
            target.startsWith("playlist:") -> strings.playlist to ""
            else -> "" to ""
        }
    }

    // ---------- Local Player Bridge ----------

    private inner class LocalPlayerBridgeImpl : YnisonLocalPlayerBridge {

        private fun isBlockedBySyncRoom(): Boolean =
            store.syncRoomController.isActiveHost || store.syncRoomController.isActiveGuest

        override suspend fun onAdoptHandoverQueue(
            adopted: AdoptedRemoteQueue,
            positionMs: Long,
            durationMs: Long,
            paused: Boolean,
            speed: Double,
        ) {
            if (released || isBlockedBySyncRoom()) return
            pendingLocalTakeoverUntilMs = 0L
            val hydrated = resolveRemotePlayables(
                playables = adopted.trackRefs,
                currentIndex = adopted.currentIndex,
                fallbackMeta = adopted.fallbackMeta,
                currentDurationMs = durationMs,
            )
            val nextRecommended = adopted.nextRecommended?.let { rec ->
                resolveRemotePlayables(listOf(rec), 0, null, 0L).firstOrNull()
            }
            store.applyCloudHandover(
                tracks = hydrated,
                adopted = adopted,
                nextRecommended = nextRecommended,
                positionMs = positionMs,
                paused = paused,
                speed = speed,
            )
        }

        override suspend fun onRemotePlay() {
            if (released || isBlockedBySyncRoom()) return
            store.playFromCloudSync()
        }

        override suspend fun onRemotePause() {
            if (released || isBlockedBySyncRoom()) return
            store.pauseFromCloudSync(publishStatus = true)
        }

        override suspend fun onLostActivityStopLocal() {
            if (released || isBlockedBySyncRoom()) return
            pendingLocalTakeoverUntilMs = 0L
            playReporter.onInterrupted(currentPositionMs())
            playReporter.flushNow()
            playReporter.setSuppressed(true)
            if (!simultaneousPlaybackEnabled) {
                store.pauseFromCloudSync(publishStatus = false)
            } else {
                mirroredTrackId = store._state.value.player.currentTrack?.id
            }
        }

        override suspend fun onRemoteSeek(positionMs: Long) {
            if (released || isBlockedBySyncRoom()) return
            store.seekToPosition(positionMs / 1000f, fromCloudSync = true)
        }

        override suspend fun onRemoteSetVolume(volume: Double) {
            if (released || isBlockedBySyncRoom()) return
            if (PlatformDeviceVolume.controlsSystemVolume) {
                val clamped = volume.toFloat().coerceIn(0f, 1f)
                PlatformDeviceVolume.setVolume(clamped)
                store.syncSystemVolumeFromCloudSync(clamped)
            } else {
                store.setVolume(volume.toFloat(), fromCloudSync = true)
            }
        }

        override suspend fun onRemoteSetSpeed(speed: Double) {
            if (released || isBlockedBySyncRoom()) return
            store.setPlaybackSpeed(speed.toFloat(), fromCloudSync = true)
        }

        override suspend fun onRemoteSetRepeat(repeatMode: RepeatMode) {
            if (released || isBlockedBySyncRoom()) return
            store.setRepeatMode(repeatMode, fromCloudSync = true)
        }

        override suspend fun onRemoteSetShuffle(enabled: Boolean) {
            if (released || isBlockedBySyncRoom()) return
            store.setShuffle(enabled, fromCloudSync = true)
        }

        override suspend fun onRemoteNext() {
            if (released || isBlockedBySyncRoom()) return
            store.nextTrack(fromCloudSync = true)
        }

        override suspend fun onRemotePrev(force: Boolean) {
            if (released || isBlockedBySyncRoom()) return
            store.prevTrack(force = force, fromCloudSync = true)
        }

        override suspend fun onRemotePlayItem(fullIndex: Int) {
            if (released || isBlockedBySyncRoom()) return
            store.selectQueueIndex(fullIndex, fromCloudSync = true)
        }

        override suspend fun onRemoteAddTracks(
            tracks: List<YnisonTrackRef>,
            insertIndex: Int?,
            source: YnisonTrackSource,
        ) {
            if (released || isBlockedBySyncRoom() || tracks.isEmpty()) return
            val playables = tracks.map { YnisonTrackPlayable(track = it) }
            val resolved = resolveRemotePlayables(playables, 0, null, 0L)
            store.addTracksFromCloudSync(resolved, insertIndex)
        }

        override suspend fun onRemoteMoveInQueue(fromFullIndex: Int, toFullIndex: Int) {
            if (released || isBlockedBySyncRoom()) return
            store.moveQueueItem(fromFullIndex, toFullIndex, fromCloudSync = true)
        }

        override suspend fun onRemoteRemoveFromQueue(fullIndices: List<Int>) {
            if (released || isBlockedBySyncRoom()) return
            store.removeFromQueue(fullIndices, fromCloudSync = true)
        }

        override suspend fun onRemoteStartSource(
            request: YnisonPlaybackStartRequest,
            analytics: YnisonAnalyticsContext,
        ) {
            if (released || isBlockedBySyncRoom()) return
            when (request) {
                is YnisonPlaybackStartRequest.PlayAlbum -> {
                    store.playTarget(ApiTarget.album(request.albumId))
                }
                is YnisonPlaybackStartRequest.PlayPlaylist -> {
                    val raw = request.playlistId.trim()
                    val target = when {
                        raw == "likes" -> "likes"
                        raw.startsWith("playlist:") -> raw
                        else -> "playlist:$raw"
                    }
                    store.playTarget(target)
                }
                is YnisonPlaybackStartRequest.PlayArtist -> {
                    store.playTarget(ApiTarget.artist(request.artistId))
                }
                is YnisonPlaybackStartRequest.PlayWave -> {
                    store.playWave(seedOverride = request.seeds.takeIf { it.isNotEmpty() })
                }
                is YnisonPlaybackStartRequest.PlayGenerative,
                is YnisonPlaybackStartRequest.PlayVideoClips,
                is YnisonPlaybackStartRequest.PlayFmRadio,
                -> Unit
            }
        }
    }

    companion object {
        const val MOBILE_BACKGROUND_GRACE_MS = 45_000L
        const val DESKTOP_BACKGROUND_GRACE_MS = 300_000L
        private const val REMOTE_INTERPOLATION_INTERVAL_MS = 500L
    }
}

private fun defaultPlatformDeviceType(): YnisonDeviceType {
    val platform = getPlatform()
    return when {
        platform.isAndroid -> YnisonDeviceType.ANDROID
        platform.isIos -> YnisonDeviceType.IOS
        else -> YnisonDeviceType.WEB_DESKTOP
    }
}

private fun YnisonConnectionState.toUiState(): CloudSyncConnectionState = when (this) {
    YnisonConnectionState.Disconnected -> CloudSyncConnectionState.Disconnected
    YnisonConnectionState.Connecting -> CloudSyncConnectionState.Connecting
    YnisonConnectionState.Connected -> CloudSyncConnectionState.Connected
    YnisonConnectionState.Reconnecting -> CloudSyncConnectionState.Reconnecting
    YnisonConnectionState.Displaced -> CloudSyncConnectionState.Displaced
    YnisonConnectionState.ProtocolV1Incompatible -> CloudSyncConnectionState.ProtocolV1Incompatible
    YnisonConnectionState.PausedByProtection -> CloudSyncConnectionState.PausedByProtection
    YnisonConnectionState.Unauthorized -> CloudSyncConnectionState.Unauthorized
}

internal sealed interface SimultaneousDriftAction {
    data class Seek(val targetSec: Float, val resetSpeed: Float) : SimultaneousDriftAction
    data class NudgeRate(val playbackRate: Float) : SimultaneousDriftAction
    data class HoldRate(val playbackRate: Float) : SimultaneousDriftAction
}

internal const val SIMULTANEOUS_SEEK_THRESHOLD_SEC = 0.55f
internal const val SIMULTANEOUS_NUDGE_THRESHOLD_SEC = 0.14f

internal fun computeSimultaneousDriftAction(
    localPosSec: Float,
    expectedSec: Float,
    baseSpeed: Float,
): SimultaneousDriftAction {
    val safeSpeed = baseSpeed.coerceIn(0.5f, 2.0f)
    val safeExpected = expectedSec.coerceAtLeast(0f)
    val drift = localPosSec - safeExpected
    val absDrift = abs(drift)
    return when {
        absDrift > SIMULTANEOUS_SEEK_THRESHOLD_SEC ->
            SimultaneousDriftAction.Seek(targetSec = safeExpected, resetSpeed = safeSpeed)
        absDrift > SIMULTANEOUS_NUDGE_THRESHOLD_SEC -> {
            val factor = if (localPosSec < safeExpected) 1.03f else 0.97f
            SimultaneousDriftAction.NudgeRate((safeSpeed * factor).coerceIn(0.5f, 2.0f))
        }
        else ->
            SimultaneousDriftAction.HoldRate(safeSpeed)
    }
}
