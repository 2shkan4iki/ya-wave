package com.yawave.app.sync.engine

import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.sync.clock.ClockSynchronizer
import com.yawave.app.sync.clock.NtpClockSynchronizer
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class IncomingGuestActionRequest(
    val senderPeerId: String,
    val request: SyncMessage.GuestActionRequest,
)

/**
 * Coordinates synchronized offline/online multi-device playback for both [SyncRole.HOST] and [SyncRole.GUEST].
 */
@OptIn(ExperimentalAtomicApi::class)
class RoomSyncEngine(
    private val transport: RoomTransport,
    private val audioPlayer: AudioPlayer,
    private val trackResolver: SyncTrackResolver,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val clockSynchronizer: ClockSynchronizer = NtpClockSynchronizer(transport, clock),
    private val driftController: DriftController = DriftController(),
    private val localPeerId: String = "peer-${clock.nowNanos()}",
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val loadReadyTimeoutMs: Long = DEFAULT_LOAD_READY_TIMEOUT_MS,
) {
    private val engineScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val _state = MutableStateFlow(RoomSyncState(transportKind = transport.kind))
    val state: StateFlow<RoomSyncState> = _state.asStateFlow()
    private val _queueState = MutableStateFlow(RoomQueueState())
    val queueState: StateFlow<RoomQueueState> = _queueState.asStateFlow()
    private val _guestPermissions = MutableStateFlow(GuestPlaybackPermissions())
    val guestPermissions: StateFlow<GuestPlaybackPermissions> = _guestPermissions.asStateFlow()
    private val _incomingGuestRequests = MutableSharedFlow<IncomingGuestActionRequest>(extraBufferCapacity = 32)
    val incomingGuestRequests: SharedFlow<IncomingGuestActionRequest> = _incomingGuestRequests.asSharedFlow()
    private val _guestActionResponses = MutableSharedFlow<SyncMessage.GuestActionResponse>(extraBufferCapacity = 32)
    val guestActionResponses: SharedFlow<SyncMessage.GuestActionResponse> = _guestActionResponses.asSharedFlow()

    private val seqCounter = AtomicLong(0L)
    private val syncMapMutex = Mutex()
    private var queueSnapshotVersion = 0L
    private val peerSyncedQueueVersion = HashMap<String, Long>()
    private var permissionsVersion = 1L
    private val peerSyncedPermissionsVersion = HashMap<String, Long>()
    @Volatile
    private var lastLoadTrackMessage: SyncMessage.LoadTrack? = null
    private val peerSyncedTrackCommandId = HashMap<String, String>()
    private val catchupCommandIds = HashMap<String, String>()
    private var incomingJob: Job? = null
    private var connectionStateJob: Job? = null
    private var clockSyncJob: Job? = null
    private var heartbeatJob: Job? = null
    private var scheduledPlayJob: Job? = null
    private var guestLoadJob: Job? = null
    private var guestPreloadJob: Job? = null
    private var transitionJob: Job? = null

    private var activeLoadCommandId: String? = null
    private var activeLoadTrackId: String? = null
    private var activeLoadExpectedPeers: Int = 0
    private var activeLoadReadyDeferred: CompletableDeferred<Unit>? = null
    private var pendingStartPositionMs: Long? = null

    private var activePreloadCommandId: String? = null
    private var activePreloadTrackId: String? = null
    private var preloadedNextTrack: SyncTrackMetadata? = null
    private var preloadedNextTrackUrl: String? = null
    private var preloadedNextExpectFlac: Boolean = false
    private var activeTransitionParams: SyncTransitionParams? = null
    private var transitionDriftMultiplier: Float = 1.0f

    suspend fun start(role: SyncRole) {
        stopInternal(stopTransport = false)
        driftController.reset()
        _queueState.value = RoomQueueState()
        _guestPermissions.value = GuestPlaybackPermissions()
        syncMapMutex.withLock {
            queueSnapshotVersion = 0L
            peerSyncedQueueVersion.clear()
            permissionsVersion = 1L
            peerSyncedPermissionsVersion.clear()
            lastLoadTrackMessage = null
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
        }
        _state.value = RoomSyncState(
            role = role,
            phase = SyncSessionPhase.CONNECTING,
            transportKind = transport.kind,
            transportState = transport.connectionState.value,
            bluetoothLatencyOffsetMs = _state.value.bluetoothLatencyOffsetMs,
        )

        incomingJob = engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.incoming.collect { envelope ->
                handleIncoming(role, envelope)
            }
        }

        clockSyncJob = engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            clockSynchronizer.snapshot.collect { snap ->
                _state.update { it.copy(clockSync = snap) }
            }
        }

        var hadConnectedBefore = false
        var lastConnectedPeerCount = 0
        connectionStateJob = engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.connectionState.collect { connState ->
                _state.update { it.copy(transportState = connState) }
                if (connState is TransportConnectionState.Connected) {
                    val prevPeerCount = lastConnectedPeerCount
                    lastConnectedPeerCount = connState.peerCount
                    if (role == SyncRole.HOST && connState.peerCount == 0 && prevPeerCount > 0) {
                        syncMapMutex.withLock {
                            peerSyncedTrackCommandId.clear()
                            catchupCommandIds.clear()
                            peerSyncedQueueVersion.clear()
                            peerSyncedPermissionsVersion.clear()
                        }
                    }
                    if (role == SyncRole.HOST && connState.peerCount > prevPeerCount) {
                        val snapshot = _queueState.value
                        if (hasQueueContent(snapshot)) {
                            transport.send(
                                SyncMessage.QueueSync(
                                    seq = nextSeq(),
                                    queueState = snapshot,
                                ),
                            )
                        }
                        transport.send(
                            SyncMessage.GuestPermissionsSync(
                                seq = nextSeq(),
                                permissions = _guestPermissions.value,
                            ),
                        )
                    }
                    if (role == SyncRole.GUEST && !hadConnectedBefore && !clockSynchronizer.snapshot.value.isSynced) {
                        hadConnectedBefore = true
                        runGuestClockSync()
                    } else if (_state.value.phase == SyncSessionPhase.CONNECTING) {
                        _state.update { it.copy(phase = SyncSessionPhase.IDLE) }
                    }
                } else {
                    hadConnectedBefore = false
                    lastConnectedPeerCount = 0
                    syncMapMutex.withLock {
                        peerSyncedTrackCommandId.clear()
                        catchupCommandIds.clear()
                        peerSyncedQueueVersion.clear()
                        peerSyncedPermissionsVersion.clear()
                    }
                }
            }
        }

        transport.start()

        if (role == SyncRole.GUEST &&
            transport.connectionState.value is TransportConnectionState.Connected &&
            !clockSynchronizer.snapshot.value.isSynced
        ) {
            runGuestClockSync()
        } else if (transport.connectionState.value is TransportConnectionState.Connected &&
            _state.value.phase == SyncSessionPhase.CONNECTING
        ) {
            _state.update { it.copy(phase = SyncSessionPhase.IDLE) }
        }
    }

    suspend fun stop() {
        stopInternal(stopTransport = true)
    }

    fun release() {
        incomingJob?.cancel()
        connectionStateJob?.cancel()
        clockSyncJob?.cancel()
        heartbeatJob?.cancel()
        scheduledPlayJob?.cancel()
        guestLoadJob?.cancel()
        guestPreloadJob?.cancel()
        transitionJob?.cancel()
        engineScope.cancel()
    }

    fun setBluetoothLatencyOffsetMs(offsetMs: Long) {
        _state.update { it.copy(bluetoothLatencyOffsetMs = offsetMs.coerceIn(-300L, 300L)) }
    }

    suspend fun resyncClock() {
        if (_state.value.role != SyncRole.GUEST) return
        runGuestClockSync()
    }

    suspend fun hostLoadTrack(
        track: SyncTrackMetadata,
        startPositionMs: Long = 0L,
        readyTimeoutMs: Long = 10_000L,
    ) {
        require(_state.value.role == SyncRole.HOST) { "hostLoadTrack can only be called in HOST role" }
        transitionJob?.cancel()
        transitionJob = null
        if (_state.value.isTransitionActive) {
            audioPlayer.cancelSyncTransition(keepIncoming = false)
        }
        clearPreloadAndTransitionState()
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        driftController.reset()

        val clampedStartMs = startPositionMs.coerceAtLeast(0L)
        pendingStartPositionMs = clampedStartMs
        syncMapMutex.withLock {
            lastLoadTrackMessage = null
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
        }

        _state.update {
            it.copy(
                phase = SyncSessionPhase.LOADING_TRACK,
                currentTrack = track,
                readyPeerIds = emptySet(),
                isTransitionActive = false,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }

        val resolved = trackResolver.resolveTrack(track, SyncRole.HOST)
        val expectFlac = resolved.expectFlac || track.audioExtension.equals("flac", ignoreCase = true)
        audioPlayer.load(
            url = resolved.localUrlOrPath,
            autoPlay = false,
            expectFlac = expectFlac,
        )
        if (!awaitPlayerReady()) {
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = audioPlayer.state.value.error ?: "Host failed to load track",
                )
            }
            return
        }
        if (clampedStartMs > 0L) {
            audioPlayer.seekTo(clampedStartMs / 1000f)
        }

        val commandId = "load-${nextSeq()}"
        val expectedPeers = (transport.connectionState.value as? TransportConnectionState.Connected)?.peerCount ?: 0
        val readyDeferred = CompletableDeferred<Unit>()
        activeLoadCommandId = commandId
        activeLoadTrackId = track.trackId
        activeLoadExpectedPeers = expectedPeers
        activeLoadReadyDeferred = readyDeferred

        val loadMessage = SyncMessage.LoadTrack(
            seq = nextSeq(),
            commandId = commandId,
            trackId = track.trackId,
            title = track.title,
            artists = track.artists,
            durationMs = track.durationMs,
            fileSizeBytes = track.fileSizeBytes,
            audioExtension = track.audioExtension,
            contentSha256Prefix = track.contentSha256Prefix,
            transferPath = track.transferPath,
            startPositionMs = clampedStartMs,
            coverPath = track.coverUrlOrLocalPath,
        )
        syncMapMutex.withLock {
            lastLoadTrackMessage = loadMessage
        }
        transport.send(loadMessage)

        if (expectedPeers > 0) {
            withTimeoutOrNull(readyTimeoutMs) {
                readyDeferred.await()
            }
        }
        activeLoadCommandId = null
        activeLoadTrackId = null
        activeLoadReadyDeferred = null

        _state.update { it.copy(phase = SyncSessionPhase.READY) }
    }

    suspend fun hostUpdateQueueState(queueState: RoomQueueState) {
        require(_state.value.role == SyncRole.HOST) { "hostUpdateQueueState can only be called in HOST role" }
        _queueState.value = queueState
        syncMapMutex.withLock {
            queueSnapshotVersion++
            peerSyncedQueueVersion.clear()
        }
        transport.send(
            SyncMessage.QueueSync(
                seq = nextSeq(),
                queueState = queueState,
            ),
        )
    }

    suspend fun hostUpdateGuestPermissions(permissions: GuestPlaybackPermissions) {
        _guestPermissions.value = permissions
        syncMapMutex.withLock {
            permissionsVersion++
            peerSyncedPermissionsVersion.clear()
        }
        if (_state.value.role == SyncRole.HOST) {
            transport.send(
                SyncMessage.GuestPermissionsSync(
                    seq = nextSeq(),
                    permissions = permissions,
                ),
            )
        }
    }

    suspend fun hostRespondToGuestAction(
        targetPeerId: String,
        requestId: String,
        action: GuestActionKind,
        decision: GuestActionDecision,
        reason: String? = null,
    ) {
        if (_state.value.role != SyncRole.HOST) return
        transport.send(
            SyncMessage.GuestActionResponse(
                seq = nextSeq(),
                requestId = requestId,
                action = action,
                decision = decision,
                reason = reason,
            ),
            targetPeerId = targetPeerId,
        )
    }

    suspend fun guestRequestAction(
        requestId: String,
        requesterName: String,
        action: GuestActionKind,
        targetPositionMs: Long? = null,
        targetQueueIndex: Int? = null,
        targetTrack: GuestRequestedTrack? = null,
    ): Boolean {
        if (_state.value.role != SyncRole.GUEST) return false
        return runCatching {
            transport.send(
                SyncMessage.GuestActionRequest(
                    seq = nextSeq(),
                    requestId = requestId,
                    requesterPeerId = localPeerId,
                    requesterName = requesterName,
                    action = action,
                    targetPositionMs = targetPositionMs,
                    targetQueueIndex = targetQueueIndex,
                    targetTrack = targetTrack,
                ),
            )
        }.isSuccess
    }

    suspend fun hostPreloadNextTrack(
        nextTrack: SyncTrackMetadata,
        transitionMode: SyncTransitionMode,
        crossfadeDurationMs: Long,
        cueInMs: Long = 0L,
    ) {
        require(_state.value.role == SyncRole.HOST) { "hostPreloadNextTrack can only be called in HOST role" }
        val clampedCueInMs = cueInMs.coerceAtLeast(0L)
        val commandId = "preload-${nextSeq()}"
        activePreloadCommandId = commandId
        activePreloadTrackId = nextTrack.trackId
        preloadedNextTrack = nextTrack

        _state.update {
            it.copy(
                preloadedNextTrackId = nextTrack.trackId,
                nextTrackReadyPeers = emptySet(),
            )
        }

        val resolved = trackResolver.resolveTrack(nextTrack, SyncRole.HOST)
        val expectFlac = resolved.expectFlac || nextTrack.audioExtension.equals("flac", ignoreCase = true)
        preloadedNextTrackUrl = resolved.localUrlOrPath
        preloadedNextExpectFlac = expectFlac
        if (audioPlayer.supportsSyncDualDeck) {
            audioPlayer.prepareSyncDeckB(
                url = resolved.localUrlOrPath,
                cueInSec = clampedCueInMs / 1000f,
                expectFlac = expectFlac,
            )
        }

        transport.send(
            SyncMessage.PreloadNextTrack(
                seq = nextSeq(),
                commandId = commandId,
                nextTrack = nextTrack,
                transitionMode = transitionMode,
                crossfadeDurationMs = crossfadeDurationMs.coerceAtLeast(0L),
                cueInMs = clampedCueInMs,
            ),
        )
    }

    suspend fun hostScheduleTransition(params: SyncTransitionParams) {
        require(_state.value.role == SyncRole.HOST) { "hostScheduleTransition can only be called in HOST role" }
        val commandId = params.commandId.ifBlank { "trans-${nextSeq()}" }
        val resolvedParams = params.copy(commandId = commandId)
        transitionJob?.cancel()
        transitionJob = null

        transport.send(
            SyncMessage.ScheduleTransition(
                seq = nextSeq(),
                commandId = commandId,
                fromTrackId = resolvedParams.fromTrackId,
                toTrackId = resolvedParams.toTrackId,
                transitionStartHostMonoMs = resolvedParams.transitionStartHostMonoMs,
                durationMs = resolvedParams.durationMs,
                deckACueOutMs = resolvedParams.deckACueOutMs,
                deckBCueInMs = resolvedParams.deckBCueInMs,
                deckAStartRate = resolvedParams.deckAStartRate,
                deckAEndRate = resolvedParams.deckAEndRate,
                deckBStartRate = resolvedParams.deckBStartRate,
                deckBEndRate = resolvedParams.deckBEndRate,
                incomingGainTrim = resolvedParams.incomingGainTrim,
                curveType = resolvedParams.curveType,
                eqPresetType = resolvedParams.eqPresetType,
                syncTempoBpm = resolvedParams.syncTempoBpm,
            ),
        )

        transitionJob = engineScope.launch {
            runScheduledTransition(resolvedParams)
        }
    }

    suspend fun hostCancelTransition(reason: String = "manual") {
        require(_state.value.role == SyncRole.HOST) { "hostCancelTransition can only be called in HOST role" }
        val commandId = activeTransitionParams?.commandId?.takeIf { it.isNotBlank() } ?: "cancel-${nextSeq()}"
        val job = transitionJob
        transitionJob = null
        job?.cancelAndJoin()
        activeTransitionParams = null
        transitionDriftMultiplier = 1.0f
        audioPlayer.cancelSyncTransition(keepIncoming = false)
        _state.update { it.copy(isTransitionActive = false) }
        transport.send(
            SyncMessage.CancelTransition(
                seq = nextSeq(),
                commandId = commandId,
                reason = reason,
            ),
        )
    }

    suspend fun hostPlay(leadTimeMs: Long = DEFAULT_PLAY_LEAD_TIME_MS) {
        require(_state.value.role == SyncRole.HOST) { "hostPlay can only be called in HOST role" }
        val track = _state.value.currentTrack ?: return
        scheduledPlayJob?.cancel()
        heartbeatJob?.cancel()

        val startPosMs = pendingStartPositionMs ?: audioPlayer.exactPositionMs()
        pendingStartPositionMs = null
        val targetHostMonoMs = clock.nowMs() + leadTimeMs.coerceAtLeast(0L)
        val commandId = "play-${nextSeq()}"

        transport.send(
            SyncMessage.ScheduledPlay(
                seq = nextSeq(),
                commandId = commandId,
                trackId = track.trackId,
                targetHostMonoMs = targetHostMonoMs,
                startPositionMs = startPosMs,
            ),
        )

        val job = engineScope.launch {
            val remainingMs = targetHostMonoMs - clock.nowMs()
            if (remainingMs > 0L) {
                delay(remainingMs)
            }
            audioPlayer.play()
            _state.update { it.copy(phase = SyncSessionPhase.PLAYING) }
            startHeartbeatLoop(track.trackId)
        }
        scheduledPlayJob = job
        job.join()
    }

    suspend fun hostPause() {
        require(_state.value.role == SyncRole.HOST) { "hostPause can only be called in HOST role" }
        val track = _state.value.currentTrack ?: return
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null

        audioPlayer.pause()
        val positionMs = audioPlayer.exactPositionMs()
        pendingStartPositionMs = positionMs
        _state.update { it.copy(phase = SyncSessionPhase.PAUSED) }

        transport.send(
            SyncMessage.Pause(
                seq = nextSeq(),
                trackId = track.trackId,
                positionMs = positionMs,
                hostMonoMs = clock.nowMs(),
            ),
        )
    }

    suspend fun hostSeek(
        targetPositionMs: Long,
        leadTimeMs: Long = DEFAULT_SEEK_LEAD_TIME_MS,
        resumeAfterSeek: Boolean? = null,
    ) {
        require(_state.value.role == SyncRole.HOST) { "hostSeek can only be called in HOST role" }
        val track = _state.value.currentTrack ?: return
        val clampedTargetMs = targetPositionMs.coerceAtLeast(0L)
        val resume = resumeAfterSeek ?: (_state.value.phase == SyncSessionPhase.PLAYING ||
            audioPlayer.state.value.status == PlaybackStatus.Playing)

        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null

        val targetHostMonoMs = clock.nowMs() + leadTimeMs.coerceAtLeast(0L)
        transport.send(
            SyncMessage.Seek(
                seq = nextSeq(),
                trackId = track.trackId,
                targetPositionMs = clampedTargetMs,
                targetHostMonoMs = targetHostMonoMs,
                resumeAfterSeek = resume,
            ),
        )

        audioPlayer.seekTo(clampedTargetMs / 1000f)
        if (resume) {
            pendingStartPositionMs = null
            val job = engineScope.launch {
                val remainingMs = targetHostMonoMs - clock.nowMs()
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
                audioPlayer.play()
                _state.update { it.copy(phase = SyncSessionPhase.PLAYING) }
                startHeartbeatLoop(track.trackId)
            }
            scheduledPlayJob = job
            job.join()
        } else {
            pendingStartPositionMs = clampedTargetMs
            audioPlayer.pause()
            _state.update { it.copy(phase = SyncSessionPhase.PAUSED) }
        }
    }

    private suspend fun stopInternal(stopTransport: Boolean) {
        transitionJob?.cancel()
        transitionJob = null
        guestPreloadJob?.cancel()
        guestPreloadJob = null
        if (_state.value.isTransitionActive) {
            audioPlayer.cancelSyncTransition(keepIncoming = false)
        }
        clearPreloadAndTransitionState()
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        guestLoadJob?.cancel()
        guestLoadJob = null
        incomingJob?.cancel()
        incomingJob = null
        connectionStateJob?.cancel()
        connectionStateJob = null
        clockSyncJob?.cancel()
        clockSyncJob = null
        activeLoadReadyDeferred?.cancel()
        activeLoadReadyDeferred = null
        activeLoadCommandId = null
        activeLoadTrackId = null
        pendingStartPositionMs = null
        syncMapMutex.withLock {
            lastLoadTrackMessage = null
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
            peerSyncedPermissionsVersion.clear()
        }
        driftController.reset()
        if (stopTransport) {
            transport.stop()
            _queueState.value = RoomQueueState()
            syncMapMutex.withLock {
                queueSnapshotVersion = 0L
                peerSyncedQueueVersion.clear()
                permissionsVersion = 1L
            }
            _guestPermissions.value = GuestPlaybackPermissions()
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.IDLE,
                    transportState = transport.connectionState.value,
                    currentPlaybackRate = 1.0f,
                    lastDriftMs = 0L,
                    lastCorrectionAction = DriftCorrectionAction.None,
                    isTransitionActive = false,
                    preloadedNextTrackId = null,
                    nextTrackReadyPeers = emptySet(),
                )
            }
        }
    }

    private suspend fun runGuestClockSync() {
        val prevPhase = _state.value.phase
        if (prevPhase == SyncSessionPhase.IDLE || prevPhase == SyncSessionPhase.CONNECTING) {
            _state.update { it.copy(phase = SyncSessionPhase.SYNCING_CLOCK) }
        }
        val burstCount = NtpClockSynchronizer.recommendedBurstCount(transport.kind)
        val snap = clockSynchronizer.runBurstSync(burstCount)
        _state.update {
            it.copy(
                clockSync = snap,
                phase = if (it.phase == SyncSessionPhase.SYNCING_CLOCK) SyncSessionPhase.IDLE else it.phase,
            )
        }
    }

    private suspend fun handleIncoming(role: SyncRole, envelope: IncomingSyncEnvelope) {
        when (role) {
            SyncRole.HOST -> handleHostIncoming(envelope)
            SyncRole.GUEST -> handleGuestIncoming(envelope)
        }
    }

    private suspend fun handleHostIncoming(envelope: IncomingSyncEnvelope) {
        when (val msg = envelope.message) {
            is SyncMessage.Ping -> {
                var queueSyncToSend: SyncMessage.QueueSync? = null
                var permissionsSyncToSend: SyncMessage.GuestPermissionsSync? = null
                var catchupLoadToSend: SyncMessage.LoadTrack? = null
                syncMapMutex.withLock {
                    if (msg.seq == 1L) {
                        peerSyncedQueueVersion.remove(envelope.senderPeerId)
                        peerSyncedPermissionsVersion.remove(envelope.senderPeerId)
                        peerSyncedTrackCommandId.remove(envelope.senderPeerId)
                    }
                    val snapshot = _queueState.value
                    if (hasQueueContent(snapshot) && peerSyncedQueueVersion[envelope.senderPeerId] != queueSnapshotVersion) {
                        peerSyncedQueueVersion[envelope.senderPeerId] = queueSnapshotVersion
                        queueSyncToSend = SyncMessage.QueueSync(
                            seq = nextSeq(),
                            queueState = snapshot,
                        )
                    }
                    if (peerSyncedPermissionsVersion[envelope.senderPeerId] != permissionsVersion) {
                        peerSyncedPermissionsVersion[envelope.senderPeerId] = permissionsVersion
                        permissionsSyncToSend = SyncMessage.GuestPermissionsSync(
                            seq = nextSeq(),
                            permissions = _guestPermissions.value,
                        )
                    }
                    val activeTrackMsg = lastLoadTrackMessage
                    if (activeTrackMsg != null && peerSyncedTrackCommandId[envelope.senderPeerId] != activeTrackMsg.commandId) {
                        peerSyncedTrackCommandId[envelope.senderPeerId] = activeTrackMsg.commandId
                        val catchupCmdId = "catchup-${activeTrackMsg.commandId}-${envelope.senderPeerId}"
                        catchupCommandIds[catchupCmdId] = envelope.senderPeerId
                        val currentPosMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                        catchupLoadToSend = activeTrackMsg.copy(
                            seq = nextSeq(),
                            commandId = catchupCmdId,
                            startPositionMs = currentPosMs,
                        )
                    }
                }
                transport.send(
                    SyncMessage.Pong(
                        seq = msg.seq,
                        clientSendMonoMs = msg.clientSendMonoMs,
                        hostRecvMonoMs = envelope.receivedLocalMonoMs,
                        hostSendMonoMs = clock.nowMs(),
                    ),
                    targetPeerId = envelope.senderPeerId,
                )
                queueSyncToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
                permissionsSyncToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
                catchupLoadToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
            }
            is SyncMessage.Ready -> {
                var catchupPeerId: String? = null
                var catchupTrackMatches = false
                var matchedActiveLoad = false
                syncMapMutex.withLock {
                    val removedPeer = catchupCommandIds.remove(msg.commandId)
                    if (removedPeer != null) {
                        catchupPeerId = removedPeer
                        catchupTrackMatches = lastLoadTrackMessage?.trackId == msg.trackId
                    } else if (msg.commandId == activeLoadCommandId && msg.trackId == activeLoadTrackId) {
                        peerSyncedTrackCommandId[envelope.senderPeerId] = msg.commandId
                        matchedActiveLoad = true
                    } else if (msg.commandId == lastLoadTrackMessage?.commandId &&
                        msg.trackId == lastLoadTrackMessage?.trackId
                    ) {
                        peerSyncedTrackCommandId[envelope.senderPeerId] = msg.commandId
                    }
                }
                val resolvedCatchupPeer = catchupPeerId
                if (resolvedCatchupPeer != null) {
                    if (catchupTrackMatches) {
                        val isHostPlaying = _state.value.phase == SyncSessionPhase.PLAYING ||
                            audioPlayer.state.value.status == PlaybackStatus.Playing
                        if (isHostPlaying) {
                            val hostNowMs = clock.nowMs()
                            val posNowMs = audioPlayer.exactPositionMs().coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.ScheduledPlay(
                                    seq = nextSeq(),
                                    commandId = "catchup-play-${nextSeq()}",
                                    trackId = msg.trackId,
                                    targetHostMonoMs = hostNowMs + CATCHUP_PLAY_LEAD_TIME_MS,
                                    startPositionMs = posNowMs + CATCHUP_PLAY_LEAD_TIME_MS,
                                ),
                                targetPeerId = resolvedCatchupPeer,
                            )
                        } else {
                            val posMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.Pause(
                                    seq = nextSeq(),
                                    trackId = msg.trackId,
                                    positionMs = posMs,
                                    hostMonoMs = clock.nowMs(),
                                ),
                                targetPeerId = resolvedCatchupPeer,
                            )
                        }
                    }
                } else if (matchedActiveLoad) {
                    val updated = _state.value.readyPeerIds + msg.peerId
                    _state.update { it.copy(readyPeerIds = updated) }
                    if (activeLoadExpectedPeers > 0 && updated.size >= activeLoadExpectedPeers) {
                        activeLoadReadyDeferred?.complete(Unit)
                    }
                }
            }
            is SyncMessage.NextTrackReady -> {
                if (msg.commandId == activePreloadCommandId && msg.trackId == activePreloadTrackId) {
                    _state.update { it.copy(nextTrackReadyPeers = it.nextTrackReadyPeers + msg.peerId) }
                }
            }
            is SyncMessage.GuestActionRequest -> {
                _incomingGuestRequests.emit(
                    IncomingGuestActionRequest(
                        senderPeerId = envelope.senderPeerId,
                        request = msg,
                    ),
                )
            }
            else -> Unit
        }
    }

    private fun handleGuestIncoming(envelope: IncomingSyncEnvelope) {
        when (val msg = envelope.message) {
            is SyncMessage.LoadTrack -> {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                guestLoadJob?.cancel()
                guestLoadJob = engineScope.launch {
                    handleGuestLoadTrack(msg)
                }
            }
            is SyncMessage.ScheduledPlay -> {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestScheduledPlay(msg)
                }
            }
            is SyncMessage.Pause -> {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestPause(msg)
                }
            }
            is SyncMessage.Seek -> {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestSeek(msg)
                }
            }
            is SyncMessage.Heartbeat -> {
                handleGuestHeartbeat(envelope, msg)
            }
            is SyncMessage.QueueSync -> {
                _queueState.value = msg.queueState
            }
            is SyncMessage.PreloadNextTrack -> {
                guestPreloadJob?.cancel()
                guestPreloadJob = engineScope.launch {
                    handleGuestPreloadNextTrack(msg)
                }
            }
            is SyncMessage.ScheduleTransition -> {
                handleGuestScheduleTransition(msg)
            }
            is SyncMessage.CancelTransition -> {
                handleGuestCancelTransition(msg)
            }
            is SyncMessage.GuestPermissionsSync -> {
                _guestPermissions.value = msg.permissions
            }
            is SyncMessage.GuestActionResponse -> {
                _guestActionResponses.tryEmit(msg)
            }
            is SyncMessage.Ping,
            is SyncMessage.Pong,
            is SyncMessage.Ready,
            is SyncMessage.NextTrackReady,
            is SyncMessage.GuestActionRequest -> Unit
        }
    }

    private suspend fun handleGuestLoadTrack(msg: SyncMessage.LoadTrack) {
        transitionJob?.cancel()
        transitionJob = null
        guestPreloadJob?.cancel()
        guestPreloadJob = null
        if (_state.value.isTransitionActive) {
            audioPlayer.cancelSyncTransition(keepIncoming = false)
        }
        clearPreloadAndTransitionState()
        driftController.reset()
        if (audioPlayer.supportsPlaybackRateControl) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = true)
        }
        val track = SyncTrackMetadata(
            trackId = msg.trackId,
            title = msg.title,
            artists = msg.artists,
            durationMs = msg.durationMs,
            fileSizeBytes = msg.fileSizeBytes,
            audioExtension = msg.audioExtension,
            contentSha256Prefix = msg.contentSha256Prefix,
            transferPath = msg.transferPath,
            coverUrlOrLocalPath = msg.coverPath,
        )
        _state.update {
            it.copy(
                phase = SyncSessionPhase.LOADING_TRACK,
                currentTrack = track,
                currentPlaybackRate = 1.0f,
                lastDriftMs = 0L,
                lastCorrectionAction = DriftCorrectionAction.None,
                isTransitionActive = false,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }

        val resolved = trackResolver.resolveTrack(track, SyncRole.GUEST)
        val expectFlac = resolved.expectFlac || track.audioExtension.equals("flac", ignoreCase = true)
        audioPlayer.load(
            url = resolved.localUrlOrPath,
            autoPlay = false,
            expectFlac = expectFlac,
        )
        if (!awaitPlayerReady()) {
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = audioPlayer.state.value.error ?: "Guest failed to load track",
                )
            }
            return
        }

        if (msg.startPositionMs > 0L) {
            audioPlayer.seekTo(msg.startPositionMs / 1000f)
        }
        val bufferedPosMs = if (msg.startPositionMs > 0L) msg.startPositionMs else audioPlayer.exactPositionMs()

        if (!clockSynchronizer.snapshot.value.isSynced) {
            withTimeoutOrNull(CLOCK_SYNC_WAIT_TIMEOUT_MS) {
                clockSynchronizer.snapshot.first { it.isSynced }
            }
        }

        _state.update { it.copy(phase = SyncSessionPhase.READY) }
        transport.send(
            SyncMessage.Ready(
                seq = nextSeq(),
                commandId = msg.commandId,
                peerId = localPeerId,
                trackId = msg.trackId,
                source = resolved.source,
                bufferedPositionMs = bufferedPosMs,
            ),
        )
    }

    private suspend fun handleGuestScheduledPlay(msg: SyncMessage.ScheduledPlay) {
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        if (!clockSynchronizer.snapshot.value.isSynced) {
            withTimeoutOrNull(CLOCK_SYNC_WAIT_TIMEOUT_MS) {
                clockSynchronizer.snapshot.first { it.isSynced }
            }
        }

        if (abs(audioPlayer.exactPositionMs() - msg.startPositionMs) > POSITION_RESEEK_TOLERANCE_MS) {
            audioPlayer.seekTo(msg.startPositionMs / 1000f)
        }

        val targetLocalMonoMs = clockSynchronizer.hostToLocalMs(msg.targetHostMonoMs) -
            _state.value.bluetoothLatencyOffsetMs -
            audioPlayer.estimatedOutputLatencyMs()
        val remainingMs = targetLocalMonoMs - clock.nowMs()
        if (remainingMs > 0L) {
            delay(remainingMs)
        }

        audioPlayer.play()
        _state.update { it.copy(phase = SyncSessionPhase.PLAYING) }
    }

    private fun handleGuestPause(msg: SyncMessage.Pause) {
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        audioPlayer.pause()
        if (audioPlayer.supportsPlaybackRateControl && driftController.activeRate != 1.0f) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = true)
        }
        driftController.reset()
        if (abs(audioPlayer.exactPositionMs() - msg.positionMs) > PAUSE_ALIGN_THRESHOLD_MS) {
            audioPlayer.seekTo(msg.positionMs / 1000f)
        }
        _state.update {
            it.copy(
                phase = SyncSessionPhase.PAUSED,
                currentPlaybackRate = 1.0f,
                lastDriftMs = 0L,
                lastCorrectionAction = DriftCorrectionAction.None,
            )
        }
    }

    private fun handleGuestSeek(msg: SyncMessage.Seek) {
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        driftController.reset()
        if (audioPlayer.supportsPlaybackRateControl) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = true)
        }
        audioPlayer.seekTo(msg.targetPositionMs / 1000f)

        if (msg.resumeAfterSeek) {
            val targetLocalMonoMs = clockSynchronizer.hostToLocalMs(msg.targetHostMonoMs) -
                _state.value.bluetoothLatencyOffsetMs -
                audioPlayer.estimatedOutputLatencyMs()
            scheduledPlayJob = engineScope.launch {
                val remainingMs = targetLocalMonoMs - clock.nowMs()
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
                audioPlayer.play()
                _state.update {
                    it.copy(
                        phase = SyncSessionPhase.PLAYING,
                        currentPlaybackRate = 1.0f,
                        lastDriftMs = 0L,
                        lastCorrectionAction = DriftCorrectionAction.None,
                    )
                }
            }
        } else {
            audioPlayer.pause()
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.PAUSED,
                    currentPlaybackRate = 1.0f,
                    lastDriftMs = 0L,
                    lastCorrectionAction = DriftCorrectionAction.None,
                )
            }
        }
    }

    private fun handleGuestHeartbeat(envelope: IncomingSyncEnvelope, msg: SyncMessage.Heartbeat) {
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        if (!msg.isPlaying) {
            if (_state.value.phase == SyncSessionPhase.PLAYING ||
                audioPlayer.state.value.status == PlaybackStatus.Playing
            ) {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                audioPlayer.pause()
                if (audioPlayer.supportsPlaybackRateControl && driftController.activeRate != 1.0f) {
                    audioPlayer.setPlaybackRate(1.0f, preservePitch = true)
                }
                driftController.reset()
                if (abs(audioPlayer.exactPositionMs() - msg.positionMs) > PAUSE_ALIGN_THRESHOLD_MS) {
                    audioPlayer.seekTo(msg.positionMs / 1000f)
                }
                _state.update {
                    it.copy(
                        phase = SyncSessionPhase.PAUSED,
                        currentPlaybackRate = 1.0f,
                        lastDriftMs = 0L,
                        lastCorrectionAction = DriftCorrectionAction.None,
                    )
                }
            }
            return
        }

        // Freeze outgoing Deck A drift-correction during active dual-deck transition so BPM ramps
        // and drift adjustments never fight each other.
        if (_state.value.isTransitionActive) return

        if (_state.value.phase != SyncSessionPhase.PLAYING) return

        val hostNowAtReceiveMs = clockSynchronizer.localToHostMs(envelope.receivedLocalMonoMs)
        val elapsedHostMs = (hostNowAtReceiveMs - msg.hostMonoMs).coerceAtLeast(0L)
        val expectedPositionMs = (
            msg.positionMs +
                (elapsedHostMs * msg.playbackRate).toLong() +
                _state.value.bluetoothLatencyOffsetMs +
                audioPlayer.estimatedOutputLatencyMs()
            ).coerceAtLeast(0L)
        val actualPositionMs = audioPlayer.exactPositionMs()
        val driftMs = expectedPositionMs - actualPositionMs

        val previousRate = driftController.activeRate
        val action = driftController.evaluate(
            expectedPositionMs = expectedPositionMs,
            actualPositionMs = actualPositionMs,
            supportsPlaybackRateControl = audioPlayer.supportsPlaybackRateControl,
            isBleTransport = transport.kind == TransportKind.LOCAL_BLE,
            nowMonoMs = envelope.receivedLocalMonoMs,
        )

        when (action) {
            DriftCorrectionAction.None -> Unit
            is DriftCorrectionAction.AdjustRate -> {
                audioPlayer.setPlaybackRate(action.rate, preservePitch = true)
            }
            is DriftCorrectionAction.HardSeek -> {
                if (audioPlayer.supportsPlaybackRateControl && previousRate != 1.0f) {
                    audioPlayer.setPlaybackRate(1.0f, preservePitch = true)
                }
                audioPlayer.seekTo(action.targetPositionMs / 1000f)
            }
        }

        _state.update {
            it.copy(
                lastDriftMs = driftMs,
                currentPlaybackRate = driftController.activeRate,
                lastCorrectionAction = action,
            )
        }
    }

    private suspend fun handleGuestPreloadNextTrack(msg: SyncMessage.PreloadNextTrack) {
        val resolved = try {
            trackResolver.resolveTrack(msg.nextTrack, SyncRole.GUEST)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            return
        }
        val expectFlac = resolved.expectFlac || msg.nextTrack.audioExtension.equals("flac", ignoreCase = true)
        preloadedNextTrack = msg.nextTrack
        preloadedNextTrackUrl = resolved.localUrlOrPath
        preloadedNextExpectFlac = expectFlac
        _state.update { it.copy(preloadedNextTrackId = msg.nextTrack.trackId) }
        if (audioPlayer.supportsSyncDualDeck) {
            audioPlayer.prepareSyncDeckB(
                url = resolved.localUrlOrPath,
                cueInSec = msg.cueInMs.coerceAtLeast(0L) / 1000f,
                expectFlac = expectFlac,
            )
        }
        transport.send(
            SyncMessage.NextTrackReady(
                seq = nextSeq(),
                commandId = msg.commandId,
                peerId = localPeerId,
                trackId = msg.nextTrack.trackId,
                source = resolved.source,
            ),
        )
    }

    private fun handleGuestScheduleTransition(msg: SyncMessage.ScheduleTransition) {
        transitionJob?.cancel()
        val params = SyncTransitionParams(
            commandId = msg.commandId,
            fromTrackId = msg.fromTrackId,
            toTrackId = msg.toTrackId,
            transitionStartHostMonoMs = msg.transitionStartHostMonoMs,
            durationMs = msg.durationMs,
            deckACueOutMs = msg.deckACueOutMs,
            deckBCueInMs = msg.deckBCueInMs,
            deckAStartRate = msg.deckAStartRate,
            deckAEndRate = msg.deckAEndRate,
            deckBStartRate = msg.deckBStartRate,
            deckBEndRate = msg.deckBEndRate,
            incomingGainTrim = msg.incomingGainTrim,
            curveType = msg.curveType,
            eqPresetType = msg.eqPresetType,
            syncTempoBpm = msg.syncTempoBpm,
        )
        transitionJob = engineScope.launch {
            guestPreloadJob?.join()
            runScheduledTransition(params)
        }
    }

    private fun handleGuestCancelTransition(msg: SyncMessage.CancelTransition) {
        transitionJob?.cancel()
        transitionJob = null
        activeTransitionParams = null
        transitionDriftMultiplier = 1.0f
        audioPlayer.cancelSyncTransition(keepIncoming = false)
        _state.update { it.copy(isTransitionActive = false) }
    }

    private suspend fun runScheduledTransition(params: SyncTransitionParams) {
        activeTransitionParams = params
        transitionDriftMultiplier = 1.0f
        _state.update { it.copy(isTransitionActive = true) }

        var completed = false
        try {
            val targetLocalMonoMs = clockSynchronizer.hostToLocalMs(params.transitionStartHostMonoMs) -
                _state.value.bluetoothLatencyOffsetMs
            val waitMs = targetLocalMonoMs - clock.nowMs()
            if (waitMs > 0L) {
                delay(waitMs)
            }

            if (!audioPlayer.supportsSyncDualDeck) {
                val fallbackUrl = preloadedNextTrackUrl
                if (fallbackUrl != null) {
                    audioPlayer.load(
                        url = fallbackUrl,
                        autoPlay = true,
                        expectFlac = preloadedNextExpectFlac,
                    )
                    if (params.deckBCueInMs > 0L) {
                        audioPlayer.seekTo(params.deckBCueInMs / 1000f)
                    }
                }
                completed = true
            } else {
                audioPlayer.startSyncDeckB()
                val safeDurationMs = params.durationMs.coerceAtLeast(1L)
                while (currentCoroutineContext().isActive) {
                    val nowHostMonoMs = clockSynchronizer.localToHostMs(
                        clock.nowMs() + _state.value.bluetoothLatencyOffsetMs,
                    )
                    val t = ((nowHostMonoMs - params.transitionStartHostMonoMs).toFloat() / safeDurationMs.toFloat())
                        .coerceIn(0f, 1f)
                    val pair = SyncTransitionEvaluator.evaluate(t, params)
                    audioPlayer.applySyncTransitionFrame(
                        outgoing = pair.outgoing,
                        incoming = pair.incoming,
                        outgoingRateMultiplier = 1.0f,
                        incomingRateMultiplier = transitionDriftMultiplier.coerceIn(0.985f, 1.015f),
                        incomingGainTrim = params.incomingGainTrim,
                    )
                    if (t >= 1.0f) break
                    delay(TRANSITION_FRAME_INTERVAL_MS)
                }
                audioPlayer.completeSyncTransition()
                completed = true
            }

            if (completed) {
                val promotedTrack = preloadedNextTrack?.takeIf { it.trackId == params.toTrackId }
                    ?: _queueState.value.upcomingTracks.firstOrNull { it.trackId == params.toTrackId }
                    ?: _state.value.currentTrack?.copy(trackId = params.toTrackId)
                    ?: SyncTrackMetadata(
                        trackId = params.toTrackId,
                        title = "",
                        artists = "",
                        durationMs = 0L,
                        fileSizeBytes = 0L,
                        audioExtension = "mp3",
                    )
                clearPreloadAndTransitionState()
                driftController.reset()
                _state.update {
                    it.copy(
                        currentTrack = promotedTrack,
                        phase = SyncSessionPhase.PLAYING,
                        isTransitionActive = false,
                        preloadedNextTrackId = null,
                        nextTrackReadyPeers = emptySet(),
                        currentPlaybackRate = 1.0f,
                        lastDriftMs = 0L,
                        lastCorrectionAction = DriftCorrectionAction.None,
                    )
                }
                if (_state.value.role == SyncRole.HOST) {
                    val transitionCommandId = "transition-${params.commandId.ifBlank { nextSeq().toString() }}"
                    syncMapMutex.withLock {
                        catchupCommandIds.clear()
                        lastLoadTrackMessage = SyncMessage.LoadTrack(
                            seq = nextSeq(),
                            commandId = transitionCommandId,
                            trackId = promotedTrack.trackId,
                            title = promotedTrack.title,
                            artists = promotedTrack.artists,
                            durationMs = promotedTrack.durationMs,
                            fileSizeBytes = promotedTrack.fileSizeBytes,
                            audioExtension = promotedTrack.audioExtension,
                            contentSha256Prefix = promotedTrack.contentSha256Prefix,
                            transferPath = promotedTrack.transferPath,
                            startPositionMs = params.deckBCueInMs.coerceAtLeast(0L),
                            coverPath = promotedTrack.coverUrlOrLocalPath,
                        )
                    }
                    startHeartbeatLoop(params.toTrackId)
                }
            }
        } finally {
            if (!completed) {
                activeTransitionParams = null
                transitionDriftMultiplier = 1.0f
                _state.update { it.copy(isTransitionActive = false) }
            }
        }
    }

    private fun clearPreloadAndTransitionState() {
        activePreloadCommandId = null
        activePreloadTrackId = null
        preloadedNextTrack = null
        preloadedNextTrackUrl = null
        preloadedNextExpectFlac = false
        activeTransitionParams = null
        transitionDriftMultiplier = 1.0f
    }

    private fun startHeartbeatLoop(trackId: String) {
        heartbeatJob?.cancel()
        heartbeatJob = engineScope.launch {
            while (isActive && _state.value.phase == SyncSessionPhase.PLAYING) {
                delay(heartbeatIntervalMs)
                if (!isActive || _state.value.phase != SyncSessionPhase.PLAYING) break
                transport.send(
                    SyncMessage.Heartbeat(
                        seq = nextSeq(),
                        hostMonoMs = clock.nowMs(),
                        trackId = trackId,
                        positionMs = audioPlayer.exactPositionMs(),
                        isPlaying = audioPlayer.state.value.status == PlaybackStatus.Playing,
                        playbackRate = 1.0f,
                    ),
                )
            }
        }
    }

    private suspend fun awaitPlayerReady(): Boolean {
        val readyState = withTimeoutOrNull(loadReadyTimeoutMs) {
            audioPlayer.state.first { s ->
                s.status == PlaybackStatus.Error ||
                    (s.status != PlaybackStatus.Loading && s.status != PlaybackStatus.Idle && !s.buffering)
            }
        } ?: return false
        return readyState.status != PlaybackStatus.Error
    }

    private fun hasQueueContent(queueState: RoomQueueState): Boolean =
        queueState.currentTrack != null || queueState.upcomingTracks.isNotEmpty()

    private fun nextSeq(): Long = seqCounter.incrementAndFetch()

    companion object {
        const val DEFAULT_PLAY_LEAD_TIME_MS: Long = 400L
        const val DEFAULT_SEEK_LEAD_TIME_MS: Long = 150L
        const val CATCHUP_PLAY_LEAD_TIME_MS: Long = 250L
        const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 1_000L
        const val DEFAULT_LOAD_READY_TIMEOUT_MS: Long = 30_000L
        private const val CLOCK_SYNC_WAIT_TIMEOUT_MS: Long = 3_000L
        private const val TRANSITION_FRAME_INTERVAL_MS: Long = 20L
        private const val POSITION_RESEEK_TOLERANCE_MS: Long = 20L
        private const val PAUSE_ALIGN_THRESHOLD_MS: Long = 40L
    }
}
