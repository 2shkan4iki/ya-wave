package com.yawave.app.network.ynison

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.ErrorLogStorage
import com.yawave.app.network.RequestClass
import com.yawave.app.network.runSuspendCatching
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import com.yawave.app.ui.state.RepeatMode
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class YnisonConnectionState {
    Disconnected,
    Connecting,
    Connected,
    Reconnecting,
    Displaced,
    ProtocolV1Incompatible,
    PausedByProtection,
    Unauthorized,
}

data class YnisonEngineSnapshot(
    val connectionState: YnisonConnectionState = YnisonConnectionState.Disconnected,
    val connectionType: YnisonConnectionType = YnisonConnectionType.STANDARD,
    val myDeviceId: String = "",
    val activeDeviceId: String? = null,
    val isActive: Boolean = false,
    val devices: List<YnisonDevice> = emptyList(),
    val remoteState: YnisonPlayerState? = null,
    val remoteVersion: YnisonStateVersion? = null,
    val remoteStateReceivedAtMs: Long = 0L,
    val v1IncompatibleActiveDevice: Boolean = false,
    val lastErrorMessage: String? = null,
    val protectionRetryAtMs: Long? = null,
)

interface YnisonLocalPlayerBridge {
    suspend fun onAdoptHandoverQueue(
        adopted: AdoptedRemoteQueue,
        positionMs: Long,
        durationMs: Long,
        paused: Boolean,
        speed: Double,
    )
    suspend fun onRemotePlay()
    suspend fun onRemotePause()
    suspend fun onLostActivityStopLocal()
    suspend fun onRemoteSeek(positionMs: Long)
    suspend fun onRemoteSetVolume(volume: Double)
    suspend fun onRemoteSetSpeed(speed: Double)
    suspend fun onRemoteSetRepeat(repeatMode: RepeatMode)
    suspend fun onRemoteSetShuffle(enabled: Boolean)
    suspend fun onRemoteNext()
    suspend fun onRemotePrev(force: Boolean)
    suspend fun onRemotePlayItem(fullIndex: Int)
    suspend fun onRemoteAddTracks(tracks: List<YnisonTrackRef>, insertIndex: Int?, source: YnisonTrackSource)
    suspend fun onRemoteMoveInQueue(fromFullIndex: Int, toFullIndex: Int)
    suspend fun onRemoteRemoveFromQueue(fullIndices: List<Int>)
    suspend fun onRemoteStartSource(request: YnisonPlaybackStartRequest, analytics: YnisonAnalyticsContext)
}

internal class YnisonCallQueue(
    scope: CoroutineScope,
) {
    enum class Kind {
        LOAD,
        STOP,
        PLAY,
        PAUSE,
        SEEK,
        VOLUME,
        SPEED,
        SOUND_OP,
        OTHER,
    }

    private data class QueuedOp(
        val kind: Kind,
        val action: suspend () -> Unit,
    )

    private val lock = SyncReLock()
    private val queue = ArrayDeque<QueuedOp>()
    private val signal = Channel<Unit>(Channel.CONFLATED)

    private val workerJob: Job = scope.launch {
        for (unused in signal) {
            while (true) {
                val next = lock.withLock { queue.removeFirstOrNull() } ?: break
                try {
                    next.action()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Bridge errors must not terminate the command dispatch loop.
                }
            }
        }
    }

    fun enqueue(kind: Kind, action: suspend () -> Unit) {
        lock.withLock {
            when (kind) {
                Kind.LOAD, Kind.STOP -> {
                    queue.removeAll { it.kind in SOUND_KINDS }
                }
                Kind.PLAY, Kind.PAUSE -> {
                    queue.removeAll { it.kind == Kind.PLAY || it.kind == Kind.PAUSE }
                }
                Kind.SEEK -> {
                    queue.removeAll { it.kind == Kind.SEEK }
                }
                Kind.VOLUME -> {
                    queue.removeAll { it.kind == Kind.VOLUME }
                }
                Kind.SPEED -> {
                    queue.removeAll { it.kind == Kind.SPEED }
                }
                Kind.SOUND_OP, Kind.OTHER -> Unit
            }
            queue.addLast(QueuedOp(kind, action))
        }
        signal.trySend(Unit)
    }

    fun clear() {
        lock.withLock {
            queue.clear()
        }
    }

    fun close() {
        clear()
        signal.close()
        workerJob.cancel()
    }

    private companion object {
        val SOUND_KINDS = setOf(Kind.PLAY, Kind.PAUSE, Kind.SEEK, Kind.SPEED, Kind.SOUND_OP)
    }
}

class YnisonSessionEngine(
    private val connector: YnisonSocketConnector,
    private val bridge: YnisonLocalPlayerBridge,
    private val scope: CoroutineScope,
    private val protectionGuard: ApiProtectionGuard? = null,
    private val clockMs: () -> Long = ::currentEpochMillis,
    private val isSafeMode: () -> Boolean = { false },
    private val reconnectPolicy: YnisonReconnectPolicy = YnisonReconnectPolicy(
        protectionGuard = protectionGuard,
        safeModeProvider = isSafeMode,
        clock = clockMs,
    ),
    private val versionTracker: YnisonVersionTracker = YnisonVersionTracker(),
) {
    private enum class ActivityGoalKind { TAKE, RELEASE }

    private data class PendingGoal(
        val kind: ActivityGoalKind,
        val targetDeviceId: String?,
        val pendingLocalSnapshot: LocalPlaybackSnapshot?,
        val startedAtMs: Long,
        val timeoutJob: Job?,
    )

    private data class PendingRemoteVolume(
        val volume: Double,
        val sentAtMs: Long,
    )

    private val _snapshot = MutableStateFlow(YnisonEngineSnapshot())
    val snapshot: StateFlow<YnisonEngineSnapshot> = _snapshot.asStateFlow()

    private val callQueue = YnisonCallQueue(scope)
    private val stateLock = SyncReLock()

    private var tokenProvider: (suspend () -> String?)? = null
    private var profileProvider: (() -> YnisonDeviceProfile)? = null
    private var initialLocalProvider: (() -> LocalPlaybackSnapshot?)? = null
    private var initialVolumeProvider: (() -> Double)? = null

    private var sessionJob: Job? = null
    private var sessionGeneration: Long = 0L
    private var activeConnection: YnisonSocketConnection? = null
    private var currentProfile: YnisonDeviceProfile? = null
    private var connectionTypeOverride: YnisonConnectionType? = null
    private var lastToken: String? = null
    private var hasConnectedOnce: Boolean = false
    private var ridCounter: Long = 0L

    private var pendingGoal: PendingGoal? = null
    private var hasUnsentEdits: Boolean = false
    private var pendingUnsentSnapshot: LocalPlaybackSnapshot? = null
    private var lastPublishedLocalSnapshot: LocalPlaybackSnapshot? = null
    private var lastLocalActionTimestampMs: Long = 0L

    private var lastSentPlayingStatus: YnisonPlayingStatus? = null
    private var lastSentPlayingStatusAtMs: Long = 0L
    private var lastKnownDeviceVolume: Double? = null
    private val pendingRemoteVolumes = mutableMapOf<String, PendingRemoteVolume>()

    fun start(
        tokenProvider: suspend () -> String?,
        profileProvider: () -> YnisonDeviceProfile,
        initialLocalProvider: () -> LocalPlaybackSnapshot?,
        initialVolumeProvider: () -> Double,
    ) {
        stateLock.withLock {
            this.tokenProvider = tokenProvider
            this.profileProvider = profileProvider
            this.initialLocalProvider = initialLocalProvider
            this.initialVolumeProvider = initialVolumeProvider
        }
        launchSessionLoop()
    }

    fun stop(releaseActivityIfActive: Boolean = false) {
        val wasActive = _snapshot.value.isActive
        val (conn, prevJob) = stateLock.withLock {
            sessionGeneration++
            val c = activeConnection
            val j = sessionJob
            clearPendingGoalLocked()
            pendingRemoteVolumes.clear()
            sessionJob = null
            activeConnection = null
            hasConnectedOnce = false
            c to j
        }
        prevJob?.cancel()
        callQueue.clear()

        if (conn != null) {
            scope.launch {
                if (releaseActivityIfActive && wasActive) {
                    runCatching {
                        conn.send(YnisonV2Request.ActiveDevice(rid = nextRid(), deviceId = null))
                    }
                }
                runCatching { conn.close("stopped") }
            }
        }

        _snapshot.update {
            it.copy(
                connectionState = YnisonConnectionState.Disconnected,
                activeDeviceId = null,
                isActive = false,
                protectionRetryAtMs = null,
            )
        }
    }

    fun reconnectNow() {
        val ready = stateLock.withLock { tokenProvider != null && profileProvider != null }
        if (!ready) return
        reconnectPolicy.reset()
        launchSessionLoop()
    }

    // ---------- Outbound APIs ----------

    suspend fun publishLocalState(snapshot: LocalPlaybackSnapshot) {
        val now = clockMs()
        val conn = stateLock.withLock {
            lastPublishedLocalSnapshot = snapshot
            lastLocalActionTimestampMs = now
            val c = activeConnection
            val state = _snapshot.value
            if (c == null || state.connectionState != YnisonConnectionState.Connected) {
                hasUnsentEdits = true
                pendingUnsentSnapshot = snapshot
                null
            } else if (!state.isActive) {
                null
            } else {
                c
            }
        } ?: return

        sendUpdateState(conn, snapshot)
    }

    suspend fun publishLocalPlayingStatus(
        status: YnisonPlayingStatus,
        isInfiniteOrLocal: Boolean = false,
    ) {
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || !state.isActive) return

        val now = clockMs()
        val limited = YnisonV2Codec.limitStatus(status, isInfiniteOrLocal = isInfiniteOrLocal)
        if (versionTracker.isStatusEcho(limited, now)) return

        val version = newVersion(now)
        versionTracker.recordOwnRevision(version.revision, version.actionTimestampMs)
        versionTracker.markPendingStatusEdit(now)
        versionTracker.recordSentStatus(limited, now)
        stateLock.withLock {
            lastSentPlayingStatus = limited
            lastSentPlayingStatusAtMs = now
            lastLocalActionTimestampMs = now
        }

        runCatching {
            conn.send(
                YnisonV2Request.PlayerStateUpdate(
                    rid = nextRid(),
                    version = version,
                    command = YnisonPlayerStateUpdateKind.UpdatePlayingStatus(limited),
                ),
            )
        }
    }

    suspend fun publishLocalOptions(
        repeatMode: RepeatMode,
        shuffleOrder: List<Int>?,
        windowSize: Int,
    ) {
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || !state.isActive) return

        val validShuffle = shuffleOrder?.takeIf {
            windowSize > 0 && YnisonQueueMapper.isValidPermutation(it, windowSize)
        }
        val options = YnisonPlayerOptions(
            repeatMode = YnisonQueueMapper.toYnisonRepeatMode(repeatMode),
            shuffleIndices = validShuffle,
        )
        val now = clockMs()
        val version = newVersion(now)
        versionTracker.recordOwnRevision(version.revision, version.actionTimestampMs)
        stateLock.withLock {
            lastLocalActionTimestampMs = now
        }

        runCatching {
            conn.send(
                YnisonV2Request.PlayerStateUpdate(
                    rid = nextRid(),
                    version = version,
                    command = YnisonPlayerStateUpdateKind.UpdateOptions(options),
                ),
            )
        }
    }

    suspend fun reportLocalProgress(
        positionMs: Long,
        durationMs: Long,
        paused: Boolean,
        speed: Double,
    ) {
        if (durationMs <= 0L) return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || !state.isActive) return

        val now = clockMs()
        val sanitizedSpeed = YnisonV2Codec.sanitizeSpeed(speed)
        val clampedPos = positionMs.coerceIn(0L, durationMs)
        val thresholdMs = if (isSafeMode()) SAFE_MODE_PROGRESS_DRIFT_MS else NORMAL_PROGRESS_DRIFT_MS

        val (conn, prev, prevAtMs) = stateLock.withLock {
            Triple(activeConnection, lastSentPlayingStatus, lastSentPlayingStatusAtMs)
        }
        if (conn == null) return

        if (prev != null &&
            prev.paused == paused &&
            prev.durationMs == durationMs &&
            abs(prev.playbackSpeed - sanitizedSpeed) <= YnisonVersionTracker.SPEED_TOLERANCE
        ) {
            val extrapolated = if (paused) {
                prev.progressMs
            } else {
                val elapsed = (now - prevAtMs).coerceAtLeast(0L)
                (prev.progressMs + (elapsed * sanitizedSpeed).toLong()).coerceIn(0L, durationMs)
            }
            if (abs(clampedPos - extrapolated) <= thresholdMs) {
                return
            }
        }

        publishLocalPlayingStatus(
            YnisonPlayingStatus(
                progressMs = clampedPos,
                durationMs = durationMs,
                paused = paused,
                playbackSpeed = sanitizedSpeed,
            ),
            isInfiniteOrLocal = false,
        )
    }

    suspend fun reportLocalVolume(volume: Double) {
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || state.myDeviceId.isBlank()) return

        val clamped = volume.coerceIn(0.0, 1.0)
        val now = clockMs()
        if (versionTracker.isVolumeEcho(clamped, now)) return

        val conn = stateLock.withLock {
            val c = activeConnection ?: return@withLock null
            val prev = lastKnownDeviceVolume
            if (prev != null && abs(prev - clamped) < VOLUME_SEND_THRESHOLD) {
                return@withLock null
            }
            lastKnownDeviceVolume = clamped
            c
        } ?: return

        versionTracker.recordSentVolume(clamped, now)
        versionTracker.markPendingVolumeEdit(now)

        runCatching {
            conn.send(
                YnisonV2Request.Volume(
                    rid = nextRid(),
                    deviceId = state.myDeviceId,
                    volume = clamped,
                ),
            )
        }
    }

    suspend fun requestLocalTakeover(localSnapshot: LocalPlaybackSnapshot?) {
        val now = clockMs()
        val state = _snapshot.value
        val conn = stateLock.withLock {
            if (localSnapshot != null) {
                lastPublishedLocalSnapshot = localSnapshot
                lastLocalActionTimestampMs = now
            }
            val c = activeConnection
            if (c == null || state.connectionState != YnisonConnectionState.Connected) {
                if (localSnapshot != null) {
                    hasUnsentEdits = true
                    pendingUnsentSnapshot = localSnapshot
                }
                null
            } else {
                c
            }
        } ?: return

        if (state.isActive) {
            if (state.v1IncompatibleActiveDevice) {
                _snapshot.update { it.copy(v1IncompatibleActiveDevice = false) }
            }
            if (localSnapshot != null) {
                sendUpdateState(conn, localSnapshot)
            }
            return
        }

        val myId = state.myDeviceId
        if (myId.isBlank()) return

        setPendingGoal(
            kind = ActivityGoalKind.TAKE,
            targetDeviceId = myId,
            pendingLocalSnapshot = localSnapshot,
            timeoutMs = TAKEOVER_TIMEOUT_MS,
        )
        runCatching {
            conn.send(YnisonV2Request.ActiveDevice(rid = nextRid(), deviceId = myId))
        }
    }

    suspend fun transferPlaybackTo(targetDeviceId: String) {
        if (targetDeviceId.isBlank()) return
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected) return

        if (state.isActive && targetDeviceId != state.myDeviceId) {
            setPendingGoal(
                kind = ActivityGoalKind.RELEASE,
                targetDeviceId = targetDeviceId,
                pendingLocalSnapshot = null,
                timeoutMs = ACTIVITY_TIMEOUT_MS,
            )
        }
        runCatching {
            conn.send(YnisonV2Request.ActiveDevice(rid = nextRid(), deviceId = targetDeviceId))
        }
    }

    suspend fun releaseActiveDevice() {
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected) return

        if (state.isActive) {
            setPendingGoal(
                kind = ActivityGoalKind.RELEASE,
                targetDeviceId = null,
                pendingLocalSnapshot = null,
                timeoutMs = ACTIVITY_TIMEOUT_MS,
            )
        }
        runCatching {
            conn.send(YnisonV2Request.ActiveDevice(rid = nextRid(), deviceId = null))
        }
    }

    suspend fun sendRemoteCommand(command: YnisonPlayerCommand) {
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || state.isActive) return

        val expectedRevision = state.remoteVersion?.revision.orEmpty()
        runCatching {
            conn.send(
                YnisonV2Request.PlayerCommandRequest(
                    rid = nextRid(),
                    expectedRevision = expectedRevision,
                    command = command,
                ),
            )
        }
    }

    suspend fun setRemoteDeviceVolume(deviceId: String, volume: Double) {
        if (deviceId.isBlank()) return
        val conn = stateLock.withLock { activeConnection } ?: return
        if (_snapshot.value.connectionState != YnisonConnectionState.Connected) return

        val clamped = volume.coerceIn(0.0, 1.0)
        val now = clockMs()
        stateLock.withLock {
            pendingRemoteVolumes[deviceId] = PendingRemoteVolume(volume = clamped, sentAtMs = now)
        }
        _snapshot.update { current ->
            val updatedDevices = current.devices.map { dev ->
                if (dev.info.deviceId == deviceId) dev.copy(volume = clamped) else dev
            }
            current.copy(devices = updatedDevices)
        }

        runCatching {
            conn.send(
                YnisonV2Request.Volume(
                    rid = nextRid(),
                    deviceId = deviceId,
                    volume = clamped,
                ),
            )
        }
    }

    suspend fun setMuteEventsIfPassive(muted: Boolean) {
        val conn = stateLock.withLock { activeConnection } ?: return
        val state = _snapshot.value
        if (state.connectionState != YnisonConnectionState.Connected || state.isActive) return

        runCatching {
            conn.send(
                YnisonV2Request.SessionParams(
                    rid = nextRid(),
                    muteEventsIfPassive = muted,
                    connectionType = YnisonConnectionType.UNSPECIFIED_TYPE,
                ),
            )
        }
    }

    suspend fun setConnectionType(connectionType: YnisonConnectionType) {
        if (connectionType == YnisonConnectionType.UNSPECIFIED_TYPE) return
        val (updatedProfile, conn) = stateLock.withLock {
            connectionTypeOverride = connectionType
            val nextProfile = currentProfile?.copy(connectionType = connectionType)
            currentProfile = nextProfile
            nextProfile to activeConnection
        }
        _snapshot.update { current ->
            val nextIsActive = if (updatedProfile != null) {
                computeIsActive(updatedProfile, current.activeDeviceId)
            } else {
                connectionType == YnisonConnectionType.PRIVATE_GROUP
            }
            current.copy(
                connectionType = connectionType,
                isActive = nextIsActive,
            )
        }

        if (conn == null || _snapshot.value.connectionState != YnisonConnectionState.Connected) {
            return
        }

        val sent = runSuspendCatching {
            conn.send(
                YnisonV2Request.SessionParams(
                    rid = nextRid(),
                    muteEventsIfPassive = false,
                    connectionType = connectionType,
                ),
            )
        }
        if (sent.isFailure) {
            reconnectNow()
        }
    }

    // ---------- Session Loop ----------

    private fun launchSessionLoop() {
        val (myGen, prevJob, prevConn) = stateLock.withLock {
            val gen = ++sessionGeneration
            val j = sessionJob
            val c = activeConnection
            sessionJob = null
            activeConnection = null
            Triple(gen, j, c)
        }
        prevJob?.cancel()
        if (prevConn != null) {
            scope.launch { runSuspendCatching { prevConn.close("restarting") } }
        }
        val newJob = scope.launch {
            runSessionLoop(myGen)
        }
        val cancelStale = stateLock.withLock {
            if (sessionGeneration == myGen) {
                sessionJob = newJob
                false
            } else {
                true
            }
        }
        if (cancelStale) {
            newJob.cancel()
        }
    }

    private suspend fun runSessionLoop(myGen: Long) {
        while (currentCoroutineContext().isActive) {
            val isCurrent = stateLock.withLock { sessionGeneration == myGen }
            if (!isCurrent) return
            if (!waitForProtectionCooldownIfNeeded()) return

            val currentTokenProvider = stateLock.withLock { tokenProvider }
            val token = try {
                currentTokenProvider?.invoke()?.trim()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (token.isNullOrBlank()) {
                _snapshot.update {
                    it.copy(
                        connectionState = YnisonConnectionState.Unauthorized,
                        isActive = false,
                        lastErrorMessage = "Missing auth token",
                    )
                }
                return
            }

            val (tokenChanged, baseProfile, overrideType, connectedBefore) = stateLock.withLock {
                val changed = lastToken != null && lastToken != token
                lastToken = token
                val prof = profileProvider?.invoke()
                Quad(changed, prof, connectionTypeOverride, hasConnectedOnce)
            }
            if (tokenChanged) {
                reconnectPolicy.onTokenChanged()
            }
            if (baseProfile == null) return

            val effectiveProfile = overrideType?.let {
                baseProfile.copy(connectionType = it)
            } ?: baseProfile
            stateLock.withLock {
                currentProfile = effectiveProfile
            }

            _snapshot.update {
                it.copy(
                    connectionState = if (connectedBefore) {
                        YnisonConnectionState.Reconnecting
                    } else {
                        YnisonConnectionState.Connecting
                    },
                    connectionType = effectiveProfile.connectionType,
                    myDeviceId = effectiveProfile.deviceId,
                    protectionRetryAtMs = null,
                )
            }

            val connectedSocket = try {
                connector.connect(token, effectiveProfile)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val safeMsg = YnisonV2Codec.scrubSensitiveText(t.message ?: "${t::class.simpleName}: Connect failed")
                runCatching { ErrorLogStorage.appendError("ynison v2 connect failed: $safeMsg") }
                val decision = reconnectPolicy.onDisconnect(clockMs())
                if (!handleReconnectDecision(decision, safeMsg)) return
                continue
            }

            val conn = connectedSocket.connection
            val accepted = stateLock.withLock {
                if (sessionGeneration == myGen) {
                    activeConnection = conn
                    true
                } else {
                    false
                }
            }
            if (!accepted) {
                runSuspendCatching { conn.close("stale_generation") }
                return
            }

            val sentConnect = sendInitialConnect(conn, effectiveProfile)
            if (!sentConnect) {
                stateLock.withLock {
                    if (activeConnection === conn) {
                        activeConnection = null
                    }
                }
                runCatching { conn.close("connect_send_failed") }
                val decision = reconnectPolicy.onDisconnect(clockMs())
                if (!handleReconnectDecision(decision, "Failed to send Connect")) return
                continue
            }

            var terminalOrHandledDecision: YnisonReconnectDecision? = null
            var lastErrorMsg: String? = null

            try {
                val firstResult = kotlinx.coroutines.withTimeoutOrNull(INITIAL_STATE_TIMEOUT_MS) {
                    conn.events.receiveCatching()
                }
                if (firstResult == null) {
                    lastErrorMsg = "Timed out waiting for initial Ynison state"
                    runCatching { ErrorLogStorage.appendError("ynison v2: $lastErrorMsg") }
                } else {
                    val firstEvent = firstResult.getOrNull()
                    if (firstEvent != null) {
                        val firstDecision = handleEvent(conn, effectiveProfile, firstEvent)
                        if (firstDecision != null && firstDecision !is YnisonReconnectDecision.ContinueWithoutReconnect) {
                            terminalOrHandledDecision = firstDecision
                            if (firstEvent is YnisonV2Event.ServerError) {
                                lastErrorMsg = firstEvent.error.message
                            }
                        } else {
                            for (event in conn.events) {
                                val decision = handleEvent(conn, effectiveProfile, event)
                                if (decision != null && decision !is YnisonReconnectDecision.ContinueWithoutReconnect) {
                                    terminalOrHandledDecision = decision
                                    if (event is YnisonV2Event.ServerError) {
                                        lastErrorMsg = event.error.message
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                runCatching { conn.close("cancelled") }
                throw ce
            } catch (t: Throwable) {
                lastErrorMsg = YnisonV2Codec.scrubSensitiveText(t.message ?: "${t::class.simpleName}")
                runCatching { ErrorLogStorage.appendError("ynison v2 loop error: $lastErrorMsg") }
            } finally {
                stateLock.withLock {
                    if (activeConnection === conn) {
                        activeConnection = null
                    }
                    clearPendingGoalLocked()
                }
                runCatching { conn.close("loop_exit") }
            }

            val decision = terminalOrHandledDecision ?: reconnectPolicy.onDisconnect(clockMs())
            if (!handleReconnectDecision(decision, lastErrorMsg)) return
        }
    }

    private suspend fun waitForProtectionCooldownIfNeeded(): Boolean {
        val guard = protectionGuard ?: return true
        while (currentCoroutineContext().isActive && guard.isBlocked(RequestClass.Catalog)) {
            val blockedUntil = guard.state.value.blockedUntilEpochMs
            val now = clockMs()
            val waitMs = (blockedUntil - now).coerceAtLeast(MIN_PROTECTION_POLL_MS)
            _snapshot.update {
                it.copy(
                    connectionState = YnisonConnectionState.PausedByProtection,
                    isActive = false,
                    protectionRetryAtMs = if (blockedUntil > now) blockedUntil else now + waitMs,
                )
            }
            delay(waitMs)
        }
        return currentCoroutineContext().isActive
    }

    private suspend fun sendInitialConnect(
        conn: YnisonSocketConnection,
        profile: YnisonDeviceProfile,
    ): Boolean {
        val now = clockMs()
        val (local, volume, lastActionTs) = stateLock.withLock {
            val l = pendingUnsentSnapshot ?: initialLocalProvider?.invoke()
            val v = (initialVolumeProvider?.invoke() ?: 1.0).coerceIn(0.0, 1.0)
            lastKnownDeviceVolume = v
            Triple(l, v, lastLocalActionTimestampMs)
        }

        val windowed = if (local != null) {
            YnisonQueueMapper.toYnisonState(local)
        } else {
            WindowedPlayerState(
                state = YnisonPlayerState(
                    playingStatus = YnisonPlayingStatus(0L, 0L, paused = true),
                    queue = YnisonQueue.EmptyQueue,
                ),
                windowToFullIndices = emptyList(),
                fullQueueSize = 0,
            )
        }

        val isLocalPlaying = local?.isPlaying == true
        val isCurrentlyActive = isLocalPlaying || profile.connectionType == YnisonConnectionType.PRIVATE_GROUP
        // Ynison v2 always sends DO_NOT_INTERCEPT_BY_DEFAULT; active state is declared on device_snapshot.
        val interception = YnisonActivityInterception.DO_NOT_INTERCEPT_BY_DEFAULT

        val shouldRewind = isCurrentlyActive &&
            !windowed.state.playingStatus.paused &&
            lastActionTs > 0L &&
            now > lastActionTs
        val connectState = if (shouldRewind) {
            val rewound = YnisonV2Codec.rewindConnectStatus(
                status = windowed.state.playingStatus,
                actionTimestampMs = lastActionTs,
                nowMs = now,
            )
            windowed.state.copy(playingStatus = rewound)
        } else {
            windowed.state
        }
        val version = newVersion(if (shouldRewind) lastActionTs else now)
        versionTracker.recordOwnRevision(version.revision, version.actionTimestampMs)
        if (windowed.fullQueueSize > 0) {
            versionTracker.recordWindowMapping(
                QueueWindowMapping(
                    revision = version.revision,
                    windowToFullIndices = windowed.windowToFullIndices,
                    fullQueueSize = windowed.fullQueueSize,
                ),
            )
        }
        versionTracker.recordSentStatus(windowed.state.playingStatus, now)
        stateLock.withLock {
            lastSentPlayingStatus = windowed.state.playingStatus
            lastSentPlayingStatusAtMs = now
        }

        return runCatching {
            conn.send(
                YnisonV2Request.Connect(
                    rid = nextRid(),
                    playerStateSnapshot = YnisonPlayerStateSnapshot(
                        state = connectState,
                        version = version,
                    ),
                    profile = profile,
                    volume = volume,
                    isCurrentlyActive = isCurrentlyActive,
                    activityInterception = interception,
                ),
            )
        }.isSuccess
    }

    // ---------- Event Handling ----------

    private suspend fun handleEvent(
        conn: YnisonSocketConnection,
        profile: YnisonDeviceProfile,
        event: YnisonV2Event,
    ): YnisonReconnectDecision? = when (event) {
        is YnisonV2Event.FullState -> {
            handleFullState(conn, profile, event)
            null
        }
        is YnisonV2Event.ForwardedPlayerStateCommand -> {
            handleForwardedPlayerStateCommand(conn, event)
            null
        }
        is YnisonV2Event.ForwardedPlayerCommand -> {
            handleForwardedPlayerCommand(conn, event)
            null
        }
        is YnisonV2Event.DeviceStatesUpdate -> {
            handleDeviceStatesUpdate(event)
            null
        }
        is YnisonV2Event.ServerError -> {
            handleServerError(event.error)
        }
    }

    private suspend fun handleFullState(
        conn: YnisonSocketConnection,
        profile: YnisonDeviceProfile,
        event: YnisonV2Event.FullState,
    ) {
        val now = clockMs()
        val full = event.fullState
        val prevSnapshot = _snapshot.value
        val wasConnected = prevSnapshot.connectionState == YnisonConnectionState.Connected
        val wasActive = prevSnapshot.isActive
        val effectiveProfile = stateLock.withLock { currentProfile ?: profile }
        val newActiveDeviceId = full.activeDeviceId
        val nowActive = computeIsActive(effectiveProfile, newActiveDeviceId)

        if (!wasConnected) {
            stateLock.withLock { hasConnectedOnce = true }
            reconnectPolicy.onConnected(now)
        }

        val activeDeviceChanged = newActiveDeviceId != prevSnapshot.activeDeviceId
        val clearV1Flag = activeDeviceChanged || nowActive

        // Sync our own known volume from server device list if present.
        full.devices.firstOrNull { it.info.deviceId == effectiveProfile.deviceId }?.let { me ->
            stateLock.withLock {
                if (lastKnownDeviceVolume == null) {
                    lastKnownDeviceVolume = me.volume
                }
            }
        }

        val goal = stateLock.withLock { pendingGoal }
        var publishSnapshotAfterTakeover: LocalPlaybackSnapshot? = null
        var shouldAdoptHandover = false
        var shouldStopLocal = false

        when {
            goal != null && goal.kind == ActivityGoalKind.TAKE && nowActive -> {
                clearPendingGoal()
                if (goal.pendingLocalSnapshot != null) {
                    // Our own takeover carrying local state: ignore pre-handover server queue.
                    publishSnapshotAfterTakeover = goal.pendingLocalSnapshot
                } else if (!wasActive) {
                    val queue = full.playerState.state.queue
                    if (queue is YnisonQueue.WaveQueue && queue.playableList.isNotEmpty()) {
                        shouldAdoptHandover = true
                    }
                }
            }
            goal != null && goal.kind == ActivityGoalKind.RELEASE && !nowActive -> {
                clearPendingGoal()
                if (wasActive) {
                    shouldStopLocal = true
                }
            }
            wasActive && !nowActive -> {
                shouldStopLocal = true
            }
            !wasActive && nowActive -> {
                val pendingLocal = stateLock.withLock { lastPublishedLocalSnapshot }
                if (versionTracker.hasPendingQueueEdit(now) && pendingLocal != null) {
                    publishSnapshotAfterTakeover = pendingLocal
                } else {
                    val verdict = versionTracker.judgeIncomingState(full.playerState.version, now)
                    if (verdict != SyncVerdict.IGNORE && full.playerState.state.queue is YnisonQueue.WaveQueue) {
                        shouldAdoptHandover = true
                    }
                }
            }
            wasActive && nowActive && event.isHandover -> {
                if (!versionTracker.hasPendingQueueEdit(now)) {
                    val verdict = versionTracker.judgeIncomingState(full.playerState.version, now)
                    if (verdict != SyncVerdict.IGNORE && full.playerState.state.queue is YnisonQueue.WaveQueue) {
                        shouldAdoptHandover = true
                    }
                }
            }
        }

        if (!nowActive) {
            versionTracker.recordForeignRevision(
                full.playerState.version.revision,
                full.playerState.version.actionTimestampMs,
            )
        }

        val mergedDevices = full.devices.map { dev ->
            applyPendingRemoteVolume(dev, effectiveProfile.deviceId, now)
        }

        _snapshot.update { current ->
            current.copy(
                connectionState = YnisonConnectionState.Connected,
                connectionType = effectiveProfile.connectionType,
                myDeviceId = effectiveProfile.deviceId,
                activeDeviceId = newActiveDeviceId,
                isActive = nowActive,
                devices = mergedDevices,
                remoteState = if (!nowActive) full.playerState.state else current.remoteState,
                remoteVersion = if (!nowActive) full.playerState.version else current.remoteVersion,
                remoteStateReceivedAtMs = if (!nowActive) now else current.remoteStateReceivedAtMs,
                v1IncompatibleActiveDevice = if (clearV1Flag) false else current.v1IncompatibleActiveDevice,
                lastErrorMessage = null,
                protectionRetryAtMs = null,
            )
        }

        if (shouldStopLocal) {
            callQueue.enqueue(YnisonCallQueue.Kind.STOP) {
                bridge.onLostActivityStopLocal()
            }
        } else if (publishSnapshotAfterTakeover != null) {
            sendUpdateState(conn, publishSnapshotAfterTakeover)
        } else if (shouldAdoptHandover) {
            adoptRemoteHandover(full.playerState, now)
        } else if (nowActive) {
            val toFlush = stateLock.withLock {
                if (hasUnsentEdits) {
                    val pending = pendingUnsentSnapshot
                    if (pending == null) {
                        hasUnsentEdits = false
                    }
                    pending
                } else {
                    null
                }
            }
            if (toFlush != null) {
                sendUpdateState(conn, toFlush)
            }
        }
    }

    private fun adoptRemoteHandover(playerStateSnapshot: YnisonPlayerStateSnapshot, nowMs: Long) {
        val state = playerStateSnapshot.state
        val adopted = YnisonQueueMapper.fromYnisonState(state) ?: return
        val rev = playerStateSnapshot.version.revision
        if (rev.isNotBlank()) {
            versionTracker.recordWindowMapping(
                QueueWindowMapping(
                    revision = rev,
                    windowToFullIndices = adopted.trackRefs.indices.toList(),
                    fullQueueSize = adopted.trackRefs.size,
                ),
            )
        }

        val status = state.playingStatus
        val speed = YnisonV2Codec.sanitizeSpeed(status.playbackSpeed)
        val extrapolated = if (!status.paused &&
            playerStateSnapshot.version.actionTimestampMs > 0L &&
            nowMs > playerStateSnapshot.version.actionTimestampMs
        ) {
            val elapsed = nowMs - playerStateSnapshot.version.actionTimestampMs
            status.progressMs + (elapsed * speed).toLong()
        } else {
            status.progressMs
        }
        val clampedPos = if (status.durationMs > 0L) {
            extrapolated.coerceIn(0L, status.durationMs)
        } else {
            extrapolated.coerceAtLeast(0L)
        }

        val effectiveStatus = status.copy(progressMs = clampedPos, playbackSpeed = speed)
        versionTracker.recordSentStatus(effectiveStatus, nowMs)
        stateLock.withLock {
            lastSentPlayingStatus = effectiveStatus
            lastSentPlayingStatusAtMs = nowMs
        }

        callQueue.enqueue(YnisonCallQueue.Kind.LOAD) {
            bridge.onAdoptHandoverQueue(
                adopted = adopted,
                positionMs = clampedPos,
                durationMs = status.durationMs.coerceAtLeast(0L),
                paused = status.paused,
                speed = speed,
            )
        }
    }

    private suspend fun handleForwardedPlayerStateCommand(
        conn: YnisonSocketConnection,
        event: YnisonV2Event.ForwardedPlayerStateCommand,
    ) {
        val now = clockMs()
        val verdict = versionTracker.judgeIncomingState(event.version, now)
        if (verdict == SyncVerdict.IGNORE) return

        val current = _snapshot.value
        if (!current.isActive) {
            val updatedState = when (val cmd = event.command) {
                is YnisonPlayerStateUpdateKind.UpdateState -> cmd.state
                is YnisonPlayerStateUpdateKind.UpdatePlayingStatus ->
                    current.remoteState?.copy(playingStatus = cmd.status)
                is YnisonPlayerStateUpdateKind.UpdateOptions ->
                    current.remoteState?.copy(options = cmd.options)
            }
            if (updatedState != null) {
                _snapshot.update {
                    it.copy(
                        remoteState = updatedState,
                        remoteVersion = event.version,
                        remoteStateReceivedAtMs = now,
                    )
                }
            }
            return
        }

        // We are active and received a conflicting foreign state update: republish authoritative local state.
        if (verdict == SyncVerdict.CONFLICT) {
            republishAuthoritativeState(conn)
        }
    }

    private suspend fun handleForwardedPlayerCommand(
        conn: YnisonSocketConnection,
        event: YnisonV2Event.ForwardedPlayerCommand,
    ) {
        if (!_snapshot.value.isActive) return

        when (val cmd = event.command) {
            is YnisonPlayerCommand.Play -> {
                callQueue.enqueue(YnisonCallQueue.Kind.PLAY) { bridge.onRemotePlay() }
            }
            is YnisonPlayerCommand.Pause -> {
                callQueue.enqueue(YnisonCallQueue.Kind.PAUSE) { bridge.onRemotePause() }
            }
            is YnisonPlayerCommand.Next -> {
                callQueue.enqueue(YnisonCallQueue.Kind.SOUND_OP) { bridge.onRemoteNext() }
            }
            is YnisonPlayerCommand.Prev -> {
                callQueue.enqueue(YnisonCallQueue.Kind.SOUND_OP) { bridge.onRemotePrev(cmd.force) }
            }
            is YnisonPlayerCommand.Seek -> {
                callQueue.enqueue(YnisonCallQueue.Kind.SEEK) { bridge.onRemoteSeek(cmd.positionMs) }
            }
            is YnisonPlayerCommand.SetRepeatMode -> {
                val mode = YnisonQueueMapper.fromYnisonRepeatMode(cmd.repeatMode)
                callQueue.enqueue(YnisonCallQueue.Kind.OTHER) { bridge.onRemoteSetRepeat(mode) }
            }
            is YnisonPlayerCommand.SetShuffleMode -> {
                val enabled = cmd.shuffleMode == YnisonShuffleMode.SHUFFLE_MODE_ON
                callQueue.enqueue(YnisonCallQueue.Kind.OTHER) { bridge.onRemoteSetShuffle(enabled) }
            }
            is YnisonPlayerCommand.SetPlaybackSpeed -> {
                val speed = YnisonV2Codec.sanitizeSpeed(cmd.speed)
                callQueue.enqueue(YnisonCallQueue.Kind.SPEED) { bridge.onRemoteSetSpeed(speed) }
            }
            is YnisonPlayerCommand.PlayItem -> {
                val fullIndex = resolveWindowIndex(event.expectedRevision, cmd.index, allowEnd = false)
                if (fullIndex == null) {
                    republishAuthoritativeState(conn)
                    return
                }
                callQueue.enqueue(YnisonCallQueue.Kind.SOUND_OP) { bridge.onRemotePlayItem(fullIndex) }
            }
            is YnisonPlayerCommand.AddTracksToQueue -> {
                val fullInsert = if (cmd.insertIndex != null) {
                    val mapped = resolveWindowIndex(event.expectedRevision, cmd.insertIndex, allowEnd = true)
                    if (mapped == null) {
                        republishAuthoritativeState(conn)
                        return
                    }
                    mapped
                } else {
                    null
                }
                callQueue.enqueue(YnisonCallQueue.Kind.OTHER) {
                    bridge.onRemoteAddTracks(cmd.tracks, fullInsert, cmd.trackSource)
                }
            }
            is YnisonPlayerCommand.MoveInQueue -> {
                val fromFull = resolveWindowIndex(event.expectedRevision, cmd.sourceIndex, allowEnd = false)
                val toFull = resolveWindowIndex(event.expectedRevision, cmd.destinationIndex, allowEnd = false)
                if (fromFull == null || toFull == null) {
                    republishAuthoritativeState(conn)
                    return
                }
                callQueue.enqueue(YnisonCallQueue.Kind.OTHER) {
                    bridge.onRemoteMoveInQueue(fromFull, toFull)
                }
            }
            is YnisonPlayerCommand.RemoveFromQueue -> {
                val fullIndices = ArrayList<Int>(cmd.indices.size)
                for (windowIdx in cmd.indices) {
                    val mapped = resolveWindowIndex(event.expectedRevision, windowIdx, allowEnd = false)
                    if (mapped == null) {
                        republishAuthoritativeState(conn)
                        return
                    }
                    fullIndices.add(mapped)
                }
                callQueue.enqueue(YnisonCallQueue.Kind.OTHER) {
                    bridge.onRemoteRemoveFromQueue(fullIndices)
                }
            }
            is YnisonPlayerCommand.PerformPlaybackRequest -> {
                callQueue.enqueue(YnisonCallQueue.Kind.LOAD) {
                    bridge.onRemoteStartSource(cmd.request, cmd.analyticsContext)
                }
            }
        }
    }

    private fun resolveWindowIndex(
        expectedRevision: String,
        windowIndex: Int,
        allowEnd: Boolean,
    ): Int? {
        if (windowIndex < 0) return null
        val mapping = if (expectedRevision.isNotBlank()) {
            versionTracker.windowForRevision(expectedRevision) ?: return null
        } else {
            versionTracker.latestWindowMapping() ?: return windowIndex
        }

        val list = mapping.windowToFullIndices
        if (windowIndex < list.size) {
            return list[windowIndex]
        }
        if (allowEnd && windowIndex == list.size) {
            return list.lastOrNull()?.plus(1) ?: mapping.fullQueueSize
        }
        return null
    }

    private fun handleDeviceStatesUpdate(event: YnisonV2Event.DeviceStatesUpdate) {
        if (event.devices.isEmpty()) return
        val now = clockMs()
        val myId = _snapshot.value.myDeviceId

        _snapshot.update { current ->
            val merged = current.devices.toMutableList()
            for (rawIncoming in event.devices) {
                val incoming = applyPendingRemoteVolume(rawIncoming, myId, now)
                val idx = merged.indexOfFirst { it.info.deviceId == incoming.info.deviceId }
                if (idx >= 0) {
                    merged[idx] = incoming
                } else {
                    merged.add(incoming)
                }
            }
            current.copy(devices = merged)
        }

        val myDevice = event.devices.firstOrNull { it.info.deviceId == myId } ?: return
        val incomingVol = myDevice.volume.coerceIn(0.0, 1.0)
        val shouldApplyVolume = stateLock.withLock {
            val prevVol = lastKnownDeviceVolume
            val changed = prevVol == null || abs(prevVol - incomingVol) > YnisonVersionTracker.VOLUME_TOLERANCE
            if (changed && !versionTracker.isVolumeEcho(incomingVol, now)) {
                lastKnownDeviceVolume = incomingVol
                true
            } else {
                false
            }
        }
        if (shouldApplyVolume) {
            // Record as sent so the local player's resulting volume callback does not bounce back.
            versionTracker.recordSentVolume(incomingVol, now)
            callQueue.enqueue(YnisonCallQueue.Kind.VOLUME) {
                bridge.onRemoteSetVolume(incomingVol)
            }
        }
    }

    private fun handleServerError(error: YnisonServerError): YnisonReconnectDecision {
        val decision = reconnectPolicy.onServerError(error, clockMs())
        if (decision is YnisonReconnectDecision.ContinueWithoutReconnect && error.isActiveDeviceV1FallbackRequired) {
            _snapshot.update {
                it.copy(
                    v1IncompatibleActiveDevice = true,
                    lastErrorMessage = error.message,
                )
            }
        }
        return decision
    }

    private suspend fun handleReconnectDecision(
        decision: YnisonReconnectDecision,
        errorMessage: String?,
    ): Boolean {
        return when (decision) {
            is YnisonReconnectDecision.ContinueWithoutReconnect -> true
            is YnisonReconnectDecision.Stop -> {
                val terminalState = when (decision.reason) {
                    YnisonStopReason.DEVICE_DISPLACED -> YnisonConnectionState.Displaced
                    YnisonStopReason.PROTOCOL_UNSUPPORTED -> YnisonConnectionState.ProtocolV1Incompatible
                    YnisonStopReason.UNAUTHORIZED -> YnisonConnectionState.Unauthorized
                }
                _snapshot.update {
                    it.copy(
                        connectionState = terminalState,
                        isActive = false,
                        lastErrorMessage = errorMessage,
                        protectionRetryAtMs = null,
                    )
                }
                false
            }
            is YnisonReconnectDecision.Retry -> {
                val guardBlocked = protectionGuard?.isBlocked(RequestClass.Catalog) == true
                val retryAt = if (guardBlocked) {
                    protectionGuard?.state?.value?.blockedUntilEpochMs
                } else {
                    null
                }
                _snapshot.update {
                    it.copy(
                        connectionState = if (guardBlocked) {
                            YnisonConnectionState.PausedByProtection
                        } else {
                            YnisonConnectionState.Reconnecting
                        },
                        isActive = false,
                        lastErrorMessage = errorMessage,
                        protectionRetryAtMs = retryAt,
                    )
                }
                if (decision.delayMs > 0L) {
                    delay(decision.delayMs)
                }
                true
            }
        }
    }

    // ---------- Helpers ----------

    private suspend fun sendUpdateState(
        conn: YnisonSocketConnection,
        snapshot: LocalPlaybackSnapshot,
    ) {
        val now = clockMs()
        val windowed = YnisonQueueMapper.toYnisonState(snapshot)
        val version = newVersion(now)

        versionTracker.recordOwnRevision(version.revision, version.actionTimestampMs)
        versionTracker.markPendingQueueEdit(now)
        versionTracker.recordWindowMapping(
            QueueWindowMapping(
                revision = version.revision,
                windowToFullIndices = windowed.windowToFullIndices,
                fullQueueSize = windowed.fullQueueSize,
            ),
        )
        versionTracker.recordSentStatus(windowed.state.playingStatus, now)
        stateLock.withLock {
            lastSentPlayingStatus = windowed.state.playingStatus
            lastSentPlayingStatusAtMs = now
            lastPublishedLocalSnapshot = snapshot
            lastLocalActionTimestampMs = now
        }

        val sent = runCatching {
            conn.send(
                YnisonV2Request.PlayerStateUpdate(
                    rid = nextRid(),
                    version = version,
                    command = YnisonPlayerStateUpdateKind.UpdateState(windowed.state),
                ),
            )
        }
        stateLock.withLock {
            if (sent.isSuccess) {
                hasUnsentEdits = false
                pendingUnsentSnapshot = null
            } else {
                hasUnsentEdits = true
                pendingUnsentSnapshot = snapshot
            }
        }
    }

    private suspend fun republishAuthoritativeState(conn: YnisonSocketConnection) {
        val authoritative = stateLock.withLock {
            lastPublishedLocalSnapshot ?: initialLocalProvider?.invoke()
        } ?: return
        sendUpdateState(conn, authoritative)
    }

    private fun setPendingGoal(
        kind: ActivityGoalKind,
        targetDeviceId: String?,
        pendingLocalSnapshot: LocalPlaybackSnapshot?,
        timeoutMs: Long,
    ) {
        val startedAt = clockMs()
        val timeoutJob = scope.launch {
            delay(timeoutMs)
            stateLock.withLock {
                if (pendingGoal?.startedAtMs == startedAt && pendingGoal?.kind == kind) {
                    pendingGoal = null
                }
            }
        }
        val prevJob = stateLock.withLock {
            val prev = pendingGoal?.timeoutJob
            pendingGoal = PendingGoal(
                kind = kind,
                targetDeviceId = targetDeviceId,
                pendingLocalSnapshot = pendingLocalSnapshot,
                startedAtMs = startedAt,
                timeoutJob = timeoutJob,
            )
            prev
        }
        prevJob?.cancel()
    }

    private fun clearPendingGoal() {
        val prevJob = stateLock.withLock { clearPendingGoalLocked() }
        prevJob?.cancel()
    }

    private fun clearPendingGoalLocked(): Job? {
        val job = pendingGoal?.timeoutJob
        pendingGoal = null
        return job
    }

    private fun applyPendingRemoteVolume(
        device: YnisonDevice,
        myDeviceId: String,
        nowMs: Long,
    ): YnisonDevice {
        val deviceId = device.info.deviceId
        if (deviceId == myDeviceId) return device
        val resolvedVol = stateLock.withLock {
            val pending = pendingRemoteVolumes[deviceId] ?: return@withLock null
            if (nowMs - pending.sentAtMs > REMOTE_VOLUME_HOLD_MS) {
                pendingRemoteVolumes.remove(deviceId)
                null
            } else if (abs(device.volume - pending.volume) <= REMOTE_VOLUME_CONFIRM_TOLERANCE) {
                pendingRemoteVolumes.remove(deviceId)
                null
            } else {
                pending.volume
            }
        }
        return if (resolvedVol != null) device.copy(volume = resolvedVol) else device
    }

    private fun computeIsActive(profile: YnisonDeviceProfile, activeDeviceId: String?): Boolean =
        profile.canBePlayer && (
            profile.connectionType == YnisonConnectionType.PRIVATE_GROUP ||
                activeDeviceId == profile.deviceId
            )

    private fun newVersion(nowMs: Long): YnisonStateVersion =
        YnisonStateVersion(
            revision = YnisonV2Codec.generateUuidV4(),
            actionTimestampMs = nowMs,
        )

    private fun nextRid(): String = stateLock.withLock {
        ridCounter += 1L
        "rid-$ridCounter"
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    companion object {
        const val ACTIVITY_TIMEOUT_MS = 5_000L
        const val TAKEOVER_TIMEOUT_MS = 10_000L
        const val INITIAL_STATE_TIMEOUT_MS = 15_000L
        const val NORMAL_PROGRESS_DRIFT_MS = 2_000L
        const val SAFE_MODE_PROGRESS_DRIFT_MS = 4_000L
        const val VOLUME_SEND_THRESHOLD = 0.01
        const val REMOTE_VOLUME_HOLD_MS = 2_000L
        const val REMOTE_VOLUME_CONFIRM_TOLERANCE = 0.025
        private const val MIN_PROTECTION_POLL_MS = 1_000L
    }
}
