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
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomNegotiator
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.TrackReadySource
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
    private val offlineModeProvider: () -> Boolean = { true },
    private val networkAvailableProvider: () -> Boolean = { false },
    private val ensureHostTrackTransferPath: (suspend (trackId: String) -> Pair<String, Long>?)? = null,
    private val localCapabilities: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
) {
    private val engineScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val _compatibility = MutableStateFlow(
        OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()),
    )
    val compatibility: StateFlow<RoomNegotiatedCompatibility> = _compatibility.asStateFlow()
    private val _state = MutableStateFlow(
        RoomSyncState(
            transportKind = transport.kind,
            compatibility = _compatibility.value,
        ),
    )
    val state: StateFlow<RoomSyncState> = _state.asStateFlow()
    private val _queueState = MutableStateFlow(RoomQueueState())
    val queueState: StateFlow<RoomQueueState> = _queueState.asStateFlow()
    private val _guestPermissions = MutableStateFlow(GuestPlaybackPermissions())
    val guestPermissions: StateFlow<GuestPlaybackPermissions> = _guestPermissions.asStateFlow()
    private val _roomDjSettings = MutableStateFlow<SyncRoomDjSettings?>(null)
    val roomDjSettings: StateFlow<SyncRoomDjSettings?> = _roomDjSettings.asStateFlow()
    private val _allDevicesOnline = MutableStateFlow(false)
    val allDevicesOnline: StateFlow<Boolean> = _allDevicesOnline.asStateFlow()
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
    private var djSettingsVersion = 0L
    private val peerSyncedDjSettingsVersion = HashMap<String, Long>()
    private val peerOnlineStatus = HashMap<String, Boolean>()
    private val peerSentLoadHasTransferPath = HashMap<String, Boolean>()
    private val peerCapabilities = LinkedHashMap<String, OfflineRoomCapabilities>()
    private val incompatiblePeerIds = mutableSetOf<String>()
    @Volatile
    private var hostCapabilitiesForGuest: OfflineRoomCapabilities? = null
    @Volatile
    private var guestPongReceivedDeferred: CompletableDeferred<Unit>? = null
    @Volatile
    private var guestRejectedByIncompatibleHost: Boolean = false
    @Volatile
    private var hasReportedConnectivity: Boolean = false
    @Volatile
    private var reportedOfflineMode: Boolean = false
    @Volatile
    private var reportedNetworkAvailable: Boolean = false
    @Volatile
    private var localTransitionUntilMonoMs: Long = 0L
    @Volatile
    private var lastControlSeq: Long = 0L
    @Volatile
    private var lastControlHostMonoMs: Long = Long.MIN_VALUE
    @Volatile
    private var driftGraceUntilMonoMs: Long = 0L
    @Volatile
    private var lastLoadTrackMessage: SyncMessage.LoadTrack? = null
    private val peerSyncedTrackCommandId = HashMap<String, String>()
    private val catchupCommandIds = HashMap<String, String>()
    @Volatile
    private var incomingJob: Job? = null
    @Volatile
    private var connectionStateJob: Job? = null
    @Volatile
    private var clockSyncJob: Job? = null
    @Volatile
    private var heartbeatJob: Job? = null
    @Volatile
    private var scheduledPlayJob: Job? = null
    @Volatile
    private var guestLoadJob: Job? = null
    @Volatile
    private var guestPreloadJob: Job? = null
    @Volatile
    private var guestSeekJob: Job? = null
    @Volatile
    private var guestPauseJob: Job? = null
    @Volatile
    private var localTransitionClearJob: Job? = null
    @Volatile
    private var transitionJob: Job? = null
    @Volatile
    private var operationsCancelled: Boolean = false
    @Volatile
    private var guestAudioStopped: Boolean = false
    @Volatile
    private var guestTransitionEventCounter: Long = 0L

    @Volatile
    private var activeLoadCommandId: String? = null
    @Volatile
    private var activeLoadTrackId: String? = null
    @Volatile
    private var activeLoadExpectedPeers: Int = 0
    @Volatile
    private var activeLoadReadyDeferred: CompletableDeferred<Unit>? = null
    @Volatile
    private var pendingStartPositionMs: Long? = null

    @Volatile
    private var activePreloadCommandId: String? = null
    @Volatile
    private var activePreloadTrackId: String? = null
    @Volatile
    private var preloadedNextTrack: SyncTrackMetadata? = null
    @Volatile
    private var preloadedNextTrackUrl: String? = null
    @Volatile
    private var preloadedNextExpectFlac: Boolean = false
    @Volatile
    private var preloadedNextUserAgent: String = ""
    @Volatile
    private var activeTransitionParams: SyncTransitionParams? = null
    @Volatile
    private var transitionDriftMultiplier: Float = 1.0f

    suspend fun start(role: SyncRole) {
        stopInternal(stopTransport = false)
        operationsCancelled = false
        guestAudioStopped = false
        driftController.reset()
        _queueState.value = RoomQueueState()
        _guestPermissions.value = GuestPlaybackPermissions()
        _roomDjSettings.value = null
        hasReportedConnectivity = false
        localTransitionUntilMonoMs = 0L
        hostCapabilitiesForGuest = null
        guestPongReceivedDeferred = null
        guestRejectedByIncompatibleHost = false
        syncMapMutex.withLock {
            queueSnapshotVersion = 0L
            peerSyncedQueueVersion.clear()
            permissionsVersion = 1L
            peerSyncedPermissionsVersion.clear()
            djSettingsVersion = 0L
            peerSyncedDjSettingsVersion.clear()
            peerOnlineStatus.clear()
            peerSentLoadHasTransferPath.clear()
            peerCapabilities.clear()
            incompatiblePeerIds.clear()
            lastLoadTrackMessage = null
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
            updateCompatibility(OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()))
            recomputeAllDevicesOnlineLocked()
        }
        _state.value = RoomSyncState(
            role = role,
            phase = SyncSessionPhase.CONNECTING,
            transportKind = transport.kind,
            transportState = transport.connectionState.value,
            bluetoothLatencyOffsetMs = _state.value.bluetoothLatencyOffsetMs,
            compatibility = _compatibility.value,
        )

        incomingJob = engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.incoming.collect { envelope ->
                try {
                    handleIncoming(role, envelope)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    _state.update { it.copy(errorMessage = err.message ?: err::class.simpleName) }
                }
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
                try {
                    _state.update { it.copy(transportState = connState) }
                    if (connState is TransportConnectionState.Connected) {
                    val prevPeerCount = lastConnectedPeerCount
                    lastConnectedPeerCount = connState.peerCount
                    if (role == SyncRole.HOST) {
                        if (connState.peerCount == 0) {
                            syncMapMutex.withLock {
                                peerSyncedTrackCommandId.clear()
                                catchupCommandIds.clear()
                                peerSyncedQueueVersion.clear()
                                peerSyncedPermissionsVersion.clear()
                                peerSyncedDjSettingsVersion.clear()
                                peerOnlineStatus.clear()
                                peerSentLoadHasTransferPath.clear()
                                peerCapabilities.clear()
                                incompatiblePeerIds.clear()
                                updateCompatibility(OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()))
                                recomputeAllDevicesOnlineLocked()
                            }
                        } else if (connState.connectedPeerIds.isNotEmpty()) {
                            val activePeers = connState.connectedPeerIds
                            var prevCompat: RoomNegotiatedCompatibility
                            var newCompat: RoomNegotiatedCompatibility
                            var peersToNotifyCompat: List<String> = emptyList()
                            var peersToNotifyQueue: List<String> = emptyList()
                            var peersToNotifyPerms: List<String> = emptyList()
                            var snapshotToResend: RoomQueueState? = null
                            var permsToResend: GuestPlaybackPermissions? = null
                            var djToResend: SyncRoomDjSettings? = null
                            syncMapMutex.withLock {
                                prevCompat = _compatibility.value
                                peerOnlineStatus.keys.removeAll { it !in activePeers }
                                peerSyncedTrackCommandId.keys.removeAll { it !in activePeers }
                                peerSyncedQueueVersion.keys.removeAll { it !in activePeers }
                                peerSyncedPermissionsVersion.keys.removeAll { it !in activePeers }
                                peerSyncedDjSettingsVersion.keys.removeAll { it !in activePeers }
                                peerSentLoadHasTransferPath.keys.removeAll { it !in activePeers }
                                peerCapabilities.keys.removeAll { it !in activePeers }
                                incompatiblePeerIds.removeAll { it !in activePeers }
                                catchupCommandIds.entries.removeAll { it.value !in activePeers }

                                newCompat = OfflineRoomNegotiator.evaluateRoom(
                                    localCapabilities,
                                    peerCapabilities.values,
                                )
                                updateCompatibility(newCompat)
                                recomputeAllDevicesOnlineLocked()

                                if (newCompat != prevCompat) {
                                    val remainingPeers = peerCapabilities.keys.toList()
                                    peersToNotifyCompat = remainingPeers
                                    if (!prevCompat.supports(OfflineRoomFeature.QUEUE_SYNC) &&
                                        newCompat.supports(OfflineRoomFeature.QUEUE_SYNC) &&
                                        hasQueueContent(_queueState.value) &&
                                        remainingPeers.isNotEmpty()
                                    ) {
                                        snapshotToResend = _queueState.value
                                        peersToNotifyQueue = remainingPeers
                                        remainingPeers.forEach { peerSyncedQueueVersion[it] = queueSnapshotVersion }
                                    }
                                    if (!prevCompat.supports(OfflineRoomFeature.GUEST_ACTIONS) &&
                                        newCompat.supports(OfflineRoomFeature.GUEST_ACTIONS) &&
                                        remainingPeers.isNotEmpty()
                                    ) {
                                        permsToResend = _guestPermissions.value
                                        peersToNotifyPerms = remainingPeers
                                        remainingPeers.forEach { peerSyncedPermissionsVersion[it] = permissionsVersion }
                                    }
                                    if (!prevCompat.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) &&
                                        newCompat.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) &&
                                        remainingPeers.isNotEmpty()
                                    ) {
                                        djToResend = _roomDjSettings.value
                                        if (djToResend != null) {
                                            remainingPeers.forEach { peerSyncedDjSettingsVersion[it] = djSettingsVersion }
                                        }
                                    }
                                }
                            }
                            if (peersToNotifyCompat.isNotEmpty()) {
                                val compatMsg = SyncMessage.RoomCompatibilitySync(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    hostVersion = localCapabilities.roomVersion,
                                    hostMinCompatibleVersion = localCapabilities.minCompatibleVersion,
                                    hostCompatibilityTag = localCapabilities.compatibilityTag,
                                    effectiveVersion = newCompat.effectiveVersion,
                                    activeFeatures = OfflineRoomFeature.encodeWireCodes(newCompat.activeFeatures),
                                )
                                for (peerId in peersToNotifyCompat) {
                                    transport.send(compatMsg, targetPeerId = peerId)
                                }
                                djToResend?.let { dj ->
                                    val msg = SyncMessage.DjSettingsSync(
                                        protocolVersion = localCapabilities.roomVersion,
                                        seq = nextSeq(),
                                        djSettings = dj,
                                    )
                                    for (peerId in peersToNotifyCompat) {
                                        transport.send(msg, targetPeerId = peerId)
                                    }
                                }
                            }
                            snapshotToResend?.let { snapshot ->
                                val msg = SyncMessage.QueueSync(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    queueState = snapshot,
                                )
                                for (peerId in peersToNotifyQueue) {
                                    transport.send(msg, targetPeerId = peerId)
                                }
                            }
                            permsToResend?.let { perms ->
                                val msg = SyncMessage.GuestPermissionsSync(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    permissions = perms,
                                )
                                for (peerId in peersToNotifyPerms) {
                                    transport.send(msg, targetPeerId = peerId)
                                }
                            }
                        }
                    }
                    val hasVerifiedPeers = syncMapMutex.withLock { peerCapabilities.isNotEmpty() }
                    if (role == SyncRole.HOST && connState.peerCount > prevPeerCount && hasVerifiedPeers) {
                        val compat = _compatibility.value
                        val snapshot = _queueState.value
                        if (compat.supports(OfflineRoomFeature.QUEUE_SYNC) && hasQueueContent(snapshot)) {
                            sendHostBroadcast(
                                SyncMessage.QueueSync(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    queueState = snapshot,
                                ),
                            )
                        }
                        if (compat.supports(OfflineRoomFeature.GUEST_ACTIONS)) {
                            sendHostBroadcast(
                                SyncMessage.GuestPermissionsSync(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    permissions = _guestPermissions.value,
                                ),
                            )
                        }
                    }
                    if (role == SyncRole.GUEST &&
                        !hadConnectedBefore &&
                        (!clockSynchronizer.snapshot.value.isSynced || hostCapabilitiesForGuest == null) &&
                        !guestRejectedByIncompatibleHost
                    ) {
                        hadConnectedBefore = true
                        runGuestClockSync()
                        if (_compatibility.value.isCompatible &&
                            _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
                        ) {
                            sendGuestPeerStatus()
                        }
                    } else if (_state.value.phase == SyncSessionPhase.CONNECTING) {
                        if (role == SyncRole.GUEST &&
                            !hadConnectedBefore &&
                            _compatibility.value.isCompatible &&
                            _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
                        ) {
                            hadConnectedBefore = true
                            sendGuestPeerStatus()
                        }
                        if (!guestRejectedByIncompatibleHost) {
                            _state.update { it.copy(phase = SyncSessionPhase.IDLE) }
                        }
                    }
                } else {
                    hadConnectedBefore = false
                    lastConnectedPeerCount = 0
                    if (role == SyncRole.GUEST && !guestRejectedByIncompatibleHost) {
                        hostCapabilitiesForGuest = null
                    }
                    if (role == SyncRole.GUEST && connState is TransportConnectionState.Failed && !connState.recoverable) {
                        cancelGuestPlaybackJobs()
                        driftController.reset()
                        clearPreloadAndTransitionState()
                        if (!guestAudioStopped) {
                            guestAudioStopped = true
                            audioPlayer.stop()
                        }
                    }
                    syncMapMutex.withLock {
                        peerSyncedTrackCommandId.clear()
                        catchupCommandIds.clear()
                        peerSyncedQueueVersion.clear()
                        peerSyncedPermissionsVersion.clear()
                        peerSyncedDjSettingsVersion.clear()
                        peerOnlineStatus.clear()
                        peerSentLoadHasTransferPath.clear()
                        peerCapabilities.clear()
                        incompatiblePeerIds.clear()
                        if (role == SyncRole.HOST || !guestRejectedByIncompatibleHost) {
                            updateCompatibility(OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()))
                        }
                        recomputeAllDevicesOnlineLocked()
                    }
                }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    _state.update { it.copy(errorMessage = err.message ?: err::class.simpleName) }
                }
            }
        }

        transport.start()

        if (role == SyncRole.GUEST &&
            transport.connectionState.value is TransportConnectionState.Connected &&
            (!clockSynchronizer.snapshot.value.isSynced || hostCapabilitiesForGuest == null) &&
            !guestRejectedByIncompatibleHost
        ) {
            if (!hadConnectedBefore) {
                hadConnectedBefore = true
                runGuestClockSync()
                if (_compatibility.value.isCompatible &&
                    _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
                ) {
                    sendGuestPeerStatus()
                }
            }
        } else if (transport.connectionState.value is TransportConnectionState.Connected &&
            _state.value.phase == SyncSessionPhase.CONNECTING
        ) {
            if (role == SyncRole.GUEST &&
                !hadConnectedBefore &&
                _compatibility.value.isCompatible &&
                _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
            ) {
                hadConnectedBefore = true
                sendGuestPeerStatus()
            }
            if (!guestRejectedByIncompatibleHost) {
                _state.update { it.copy(phase = SyncSessionPhase.IDLE) }
            }
        }
    }

    suspend fun stop(stopGuestAudio: Boolean = true) {
        stopInternal(stopTransport = true, stopGuestAudio = stopGuestAudio)
    }

    /**
     * Synchronously cancels all in-flight sync jobs so no background load/play/seek coroutine
     * can race with an immediate leave/teardown audio stop.
     */
    fun cancelActiveOperations() {
        operationsCancelled = true
        cancelGuestPlaybackJobs()
        heartbeatJob?.cancel()
        heartbeatJob = null
        incomingJob?.cancel()
        incomingJob = null
        connectionStateJob?.cancel()
        connectionStateJob = null
        clockSyncJob?.cancel()
        clockSyncJob = null
        activeLoadReadyDeferred?.cancel()
        activeLoadReadyDeferred = null
    }

    private fun cancelGuestPlaybackJobs() {
        transitionJob?.cancel()
        transitionJob = null
        guestPreloadJob?.cancel()
        guestPreloadJob = null
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        guestLoadJob?.cancel()
        guestLoadJob = null
        guestSeekJob?.cancel()
        guestSeekJob = null
        guestPauseJob?.cancel()
        guestPauseJob = null
        localTransitionClearJob?.cancel()
        localTransitionClearJob = null
    }

    fun release() {
        cancelActiveOperations()
        engineScope.cancel()
    }

    fun setBluetoothLatencyOffsetMs(offsetMs: Long) {
        _state.update { it.copy(bluetoothLatencyOffsetMs = offsetMs.coerceIn(-300L, 300L)) }
    }

    suspend fun resyncClock() {
        if (_state.value.role != SyncRole.GUEST) return
        runGuestClockSync()
    }

    suspend fun onForegroundResumed() {
        if (_state.value.role != SyncRole.GUEST) return
        runCatching { transport.reconnectIfNeeded() }
        if (transport.connectionState.value is TransportConnectionState.Connected) {
            runCatching { runGuestClockSync() }
            if (_compatibility.value.isCompatible &&
                _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
            ) {
                sendGuestPeerStatus()
            }
        }
    }

    suspend fun reportLocalConnectivity(offlineMode: Boolean, networkAvailable: Boolean) {
        reportedOfflineMode = offlineMode
        reportedNetworkAvailable = networkAvailable
        hasReportedConnectivity = true
        recomputeAllDevicesOnline()
        if (_state.value.role == SyncRole.GUEST &&
            _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC) &&
            transport.connectionState.value is TransportConnectionState.Connected
        ) {
            transport.send(
                SyncMessage.PeerStatus(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    peerId = localPeerId,
                    offlineMode = offlineMode,
                    networkAvailable = networkAvailable,
                ),
            )
        }
    }

    suspend fun hostUpdateDjSettings(settings: SyncRoomDjSettings) {
        _roomDjSettings.value = settings
        syncMapMutex.withLock {
            djSettingsVersion++
            peerSyncedDjSettingsVersion.clear()
        }
        if (_state.value.role == SyncRole.HOST &&
            _compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)
        ) {
            sendHostBroadcast(
                SyncMessage.DjSettingsSync(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    djSettings = settings,
                ),
            )
        }
    }

    suspend fun hostAttachCurrentTrack(
        track: SyncTrackMetadata,
        positionMs: Long,
        isPlaying: Boolean,
    ) {
        require(_state.value.role == SyncRole.HOST) { "hostAttachCurrentTrack can only be called in HOST role" }
        transitionJob?.cancel()
        transitionJob = null
        clearPreloadAndTransitionState()
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        driftController.reset()

        val clampedPosMs = positionMs.coerceAtLeast(0L)
        pendingStartPositionMs = if (isPlaying) null else clampedPosMs
        recomputeAllDevicesOnline()

        val commandId = "attach-${nextSeq()}"
        val loadMessage = buildHostLoadTrackMessage(
            commandId = commandId,
            track = track,
            startPositionMs = clampedPosMs,
            isTransition = false,
            autoPlayOnReady = isPlaying,
        )
        syncMapMutex.withLock {
            lastLoadTrackMessage = loadMessage
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
            peerSentLoadHasTransferPath.clear()
        }
        activeLoadCommandId = null
        activeLoadTrackId = null
        activeLoadExpectedPeers = 0
        activeLoadReadyDeferred = null

        _state.update {
            it.copy(
                phase = if (isPlaying) SyncSessionPhase.PLAYING else SyncSessionPhase.PAUSED,
                currentTrack = track,
                readyPeerIds = emptySet(),
                isTransitionActive = false,
                activeTransitionEvent = null,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }

        val peerCount = (transport.connectionState.value as? TransportConnectionState.Connected)?.peerCount ?: 0
        if (peerCount > 0) {
            sendHostBroadcast(loadMessage)
        }
        if (isPlaying) {
            startHeartbeatLoop(track.trackId)
        }
    }

    suspend fun hostNotifyLocalTransition(
        track: SyncTrackMetadata,
        startPositionMs: Long,
        transitionDurationMs: Long,
        djMode: Boolean,
        isPlaying: Boolean = true,
    ) {
        require(_state.value.role == SyncRole.HOST) { "hostNotifyLocalTransition can only be called in HOST role" }
        transitionJob?.cancel()
        transitionJob = null
        clearPreloadAndTransitionState()
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        driftController.reset()

        val clampedStartMs = startPositionMs.coerceAtLeast(0L)
        val clampedDurationMs = transitionDurationMs.coerceAtLeast(0L)
        pendingStartPositionMs = if (isPlaying) null else clampedStartMs
        recomputeAllDevicesOnline()

        val commandId = "localtrans-${nextSeq()}"
        val loadMessage = buildHostLoadTrackMessage(
            commandId = commandId,
            track = track,
            startPositionMs = clampedStartMs,
            isTransition = clampedDurationMs > 0L,
            transitionDurationMs = clampedDurationMs,
            transitionDjMode = djMode,
            autoPlayOnReady = isPlaying,
        )
        syncMapMutex.withLock {
            lastLoadTrackMessage = loadMessage
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
            peerSentLoadHasTransferPath.clear()
        }
        activeLoadCommandId = null
        activeLoadTrackId = null
        activeLoadExpectedPeers = 0
        activeLoadReadyDeferred = null

        sendHostBroadcast(loadMessage)

        _state.update {
            it.copy(
                phase = if (isPlaying) SyncSessionPhase.PLAYING else SyncSessionPhase.PAUSED,
                currentTrack = track,
                readyPeerIds = emptySet(),
                isTransitionActive = false,
                activeTransitionEvent = null,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }
        if (isPlaying) {
            startHeartbeatLoop(track.trackId)
        }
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
            peerSentLoadHasTransferPath.clear()
        }

        _state.update {
            it.copy(
                phase = SyncSessionPhase.LOADING_TRACK,
                currentTrack = track,
                readyPeerIds = emptySet(),
                isTransitionActive = false,
                activeTransitionEvent = null,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }

        val resolved = trackResolver.resolveTrack(track, SyncRole.HOST)
        _state.update { it.copy(activeTrackSource = resolved.source) }
        val expectFlac = if (resolved.source == TrackReadySource.DOWNLOADED_FROM_HOST) {
            resolved.expectFlac || track.audioExtension.equals("flac", ignoreCase = true)
        } else {
            resolved.expectFlac
        }
        audioPlayer.load(
            url = resolved.localUrlOrPath,
            userAgent = resolved.userAgent,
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

        recomputeAllDevicesOnline()
        val commandId = "load-${nextSeq()}"
        val loadMessage = buildHostLoadTrackMessage(
            commandId = commandId,
            track = track,
            startPositionMs = clampedStartMs,
        )
        val connState = transport.connectionState.value as? TransportConnectionState.Connected
        val expectedPeers = syncMapMutex.withLock {
            lastLoadTrackMessage = loadMessage
            if (connState == null) {
                0
            } else if (connState.connectedPeerIds.isNotEmpty()) {
                (connState.connectedPeerIds - incompatiblePeerIds).size
            } else {
                (connState.peerCount - incompatiblePeerIds.size).coerceAtLeast(0)
            }
        }
        val readyDeferred = CompletableDeferred<Unit>()
        activeLoadCommandId = commandId
        activeLoadTrackId = track.trackId
        activeLoadExpectedPeers = expectedPeers
        activeLoadReadyDeferred = readyDeferred

        sendHostBroadcast(loadMessage)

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
        if (_compatibility.value.supports(OfflineRoomFeature.QUEUE_SYNC)) {
            sendHostBroadcast(
                SyncMessage.QueueSync(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    queueState = queueState,
                ),
            )
        }
    }

    suspend fun hostUpdateGuestPermissions(permissions: GuestPlaybackPermissions) {
        _guestPermissions.value = permissions
        syncMapMutex.withLock {
            permissionsVersion++
            peerSyncedPermissionsVersion.clear()
        }
        if (_state.value.role == SyncRole.HOST &&
            _compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)
        ) {
            sendHostBroadcast(
                SyncMessage.GuestPermissionsSync(
                    protocolVersion = localCapabilities.roomVersion,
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
                protocolVersion = localCapabilities.roomVersion,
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
        if (!_compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)) return false
        return runCatching {
            transport.send(
                SyncMessage.GuestActionRequest(
                    protocolVersion = localCapabilities.roomVersion,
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
        val expectFlac = if (resolved.source == TrackReadySource.DOWNLOADED_FROM_HOST) {
            resolved.expectFlac || nextTrack.audioExtension.equals("flac", ignoreCase = true)
        } else {
            resolved.expectFlac
        }
        preloadedNextTrackUrl = resolved.localUrlOrPath
        preloadedNextExpectFlac = expectFlac
        if (audioPlayer.supportsSyncDualDeck) {
            audioPlayer.prepareSyncDeckB(
                url = resolved.localUrlOrPath,
                cueInSec = clampedCueInMs / 1000f,
                expectFlac = expectFlac,
            )
        }

        if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
            sendHostBroadcast(
                SyncMessage.PreloadNextTrack(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    commandId = commandId,
                    nextTrack = nextTrack,
                    transitionMode = transitionMode,
                    crossfadeDurationMs = crossfadeDurationMs.coerceAtLeast(0L),
                    cueInMs = clampedCueInMs,
                ),
            )
        }
    }

    suspend fun hostScheduleTransition(params: SyncTransitionParams) {
        require(_state.value.role == SyncRole.HOST) { "hostScheduleTransition can only be called in HOST role" }
        val commandId = params.commandId.ifBlank { "trans-${nextSeq()}" }
        val resolvedParams = params.copy(commandId = commandId)
        transitionJob?.cancel()
        transitionJob = null

        if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
            sendHostBroadcast(
                SyncMessage.ScheduleTransition(
                    protocolVersion = localCapabilities.roomVersion,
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
        }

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
        localTransitionClearJob?.cancel()
        localTransitionClearJob = null
        _state.update { it.copy(isTransitionActive = false, activeTransitionEvent = null) }
        if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
            sendHostBroadcast(
                SyncMessage.CancelTransition(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    commandId = commandId,
                    reason = reason,
                ),
            )
        }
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

        sendHostBroadcast(
            SyncMessage.ScheduledPlay(
                protocolVersion = localCapabilities.roomVersion,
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

        sendHostBroadcast(
            SyncMessage.Pause(
                protocolVersion = localCapabilities.roomVersion,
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
        sendHostBroadcast(
            SyncMessage.Seek(
                protocolVersion = localCapabilities.roomVersion,
                seq = nextSeq(),
                trackId = track.trackId,
                targetPositionMs = clampedTargetMs,
                targetHostMonoMs = targetHostMonoMs,
                resumeAfterSeek = resume,
            ),
        )

        if (resume) {
            pendingStartPositionMs = null
            val job = engineScope.launch {
                val remainingMs = targetHostMonoMs - clock.nowMs()
                if (remainingMs > 0L) {
                    audioPlayer.pause()
                    audioPlayer.seekTo(clampedTargetMs / 1000f)
                    delay(remainingMs)
                } else {
                    val lateMs = (-remainingMs).coerceAtLeast(0L)
                    val compensatedMs = if (track.durationMs > 0L) {
                        (clampedTargetMs + lateMs).coerceAtMost(track.durationMs)
                    } else {
                        clampedTargetMs + lateMs
                    }
                    audioPlayer.seekTo(compensatedMs / 1000f)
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
            audioPlayer.seekTo(clampedTargetMs / 1000f)
            _state.update { it.copy(phase = SyncSessionPhase.PAUSED) }
        }
    }

    private suspend fun stopInternal(
        stopTransport: Boolean,
        stopGuestAudio: Boolean = true,
    ) {
        val wasGuest = _state.value.role == SyncRole.GUEST
        val wasTransitionActive = _state.value.isTransitionActive
        cancelActiveOperations()
        if (stopTransport && wasGuest) {
            if (stopGuestAudio && !guestAudioStopped) {
                guestAudioStopped = true
                audioPlayer.stop()
            } else {
                guestAudioStopped = true
            }
        } else if (wasTransitionActive) {
            audioPlayer.cancelSyncTransition(keepIncoming = false)
        }
        clearPreloadAndTransitionState()
        activeLoadCommandId = null
        activeLoadTrackId = null
        pendingStartPositionMs = null
        localTransitionUntilMonoMs = 0L
        lastControlSeq = 0L
        lastControlHostMonoMs = Long.MIN_VALUE
        driftGraceUntilMonoMs = 0L
        guestTransitionEventCounter = 0L
        hostCapabilitiesForGuest = null
        guestPongReceivedDeferred = null
        guestRejectedByIncompatibleHost = false
        syncMapMutex.withLock {
            lastLoadTrackMessage = null
            peerSyncedTrackCommandId.clear()
            catchupCommandIds.clear()
            peerSyncedPermissionsVersion.clear()
            peerSyncedDjSettingsVersion.clear()
            peerOnlineStatus.clear()
            peerSentLoadHasTransferPath.clear()
            peerCapabilities.clear()
            incompatiblePeerIds.clear()
        }
        driftController.reset()
        if (stopTransport) {
            transport.stop()
            _queueState.value = RoomQueueState()
            syncMapMutex.withLock {
                queueSnapshotVersion = 0L
                peerSyncedQueueVersion.clear()
                permissionsVersion = 1L
                djSettingsVersion = 0L
            }
            _guestPermissions.value = GuestPlaybackPermissions()
            _roomDjSettings.value = null
            _allDevicesOnline.value = false
            updateCompatibility(OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()))
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.IDLE,
                    transportState = transport.connectionState.value,
                    currentPlaybackRate = 1.0f,
                    lastDriftMs = 0L,
                    lastCorrectionAction = DriftCorrectionAction.None,
                    isTransitionActive = false,
                    activeTransitionEvent = null,
                    preloadedNextTrackId = null,
                    nextTrackReadyPeers = emptySet(),
                    activeTrackSource = null,
                    compatibility = _compatibility.value,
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
        val (offlineMode, networkAvailable) = currentLocalConnectivity()
        val supportsOnline = localCapabilities.supportedFeatures.contains(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        val deferred = CompletableDeferred<Unit>()
        guestPongReceivedDeferred = deferred
        val snap = clockSynchronizer.runBurstSync(
            burstCount = burstCount,
            localCapabilities = localCapabilities,
            offlineMode = if (supportsOnline) offlineMode else null,
            networkAvailable = if (supportsOnline) networkAvailable else null,
        )
        if (snap.isSynced && hostCapabilitiesForGuest == null && clockSynchronizer is NtpClockSynchronizer) {
            withTimeoutOrNull(200L) { deferred.await() }
        }
        if (guestPongReceivedDeferred === deferred) {
            guestPongReceivedDeferred = null
        }
        _state.update {
            it.copy(
                clockSync = snap,
                phase = if (it.phase == SyncSessionPhase.SYNCING_CLOCK && !guestRejectedByIncompatibleHost) {
                    SyncSessionPhase.IDLE
                } else {
                    it.phase
                },
            )
        }
        if (!_compatibility.value.isCompatible) {
            runCatching { transport.stop() }
        }
    }

    private suspend fun handleIncoming(role: SyncRole, envelope: IncomingSyncEnvelope) {
        when (role) {
            SyncRole.HOST -> handleHostIncoming(envelope)
            SyncRole.GUEST -> handleGuestIncoming(envelope)
        }
    }

    private suspend fun handleHostIncoming(envelope: IncomingSyncEnvelope) {
        val msg = envelope.message
        if (msg !is SyncMessage.Ping) {
            val isRejected = syncMapMutex.withLock { envelope.senderPeerId in incompatiblePeerIds }
            if (isRejected) return
        }
        when (msg) {
            is SyncMessage.Ping -> {
                val peerCaps = OfflineRoomVersion.resolvePeerCapabilities(
                    roomVersion = msg.protocolVersion,
                    minCompatibleVersion = msg.minCompatibleVersion,
                    compatibilityTag = msg.compatibilityTag,
                    supportedFeatureCodes = msg.supportedFeatures,
                    assumeLegacyUnversionedWhenMissingMetadata = true,
                )
                val pairResult = OfflineRoomNegotiator.evaluatePair(localCapabilities, peerCaps)
                var rejectionReason: RoomIncompatibilityReason? = if (!pairResult.isCompatible) {
                    pairResult.incompatibilityReason ?: RoomIncompatibilityReason.REMOTE_TOO_OLD
                } else {
                    null
                }

                var queueSyncToSend: SyncMessage.QueueSync? = null
                var permissionsSyncToSend: SyncMessage.GuestPermissionsSync? = null
                var djSettingsSyncToSend: SyncMessage.DjSettingsSync? = null
                var catchupLoadToSend: SyncMessage.LoadTrack? = null
                var needsLazyTransferTrackId: String? = null
                var expectedCatchupCmdId: String? = null
                var newCompat = _compatibility.value
                var peersToNotifyCompat: List<String> = emptyList()
                syncMapMutex.withLock {
                    if (rejectionReason == null) {
                        val candidateRoomCompat = OfflineRoomNegotiator.evaluateRoom(
                            localCapabilities,
                            (peerCapabilities + (envelope.senderPeerId to peerCaps)).values,
                        )
                        if (!candidateRoomCompat.isCompatible) {
                            rejectionReason = candidateRoomCompat.incompatibilityReason ?: RoomIncompatibilityReason.REMOTE_TOO_OLD
                        }
                    }
                    if (rejectionReason != null) {
                        incompatiblePeerIds += envelope.senderPeerId
                        peerCapabilities.remove(envelope.senderPeerId)
                        peerOnlineStatus.remove(envelope.senderPeerId)
                        peerSyncedTrackCommandId.remove(envelope.senderPeerId)
                        peerSyncedQueueVersion.remove(envelope.senderPeerId)
                        peerSyncedPermissionsVersion.remove(envelope.senderPeerId)
                        peerSyncedDjSettingsVersion.remove(envelope.senderPeerId)
                        peerSentLoadHasTransferPath.remove(envelope.senderPeerId)
                        catchupCommandIds.entries.removeAll { it.value == envelope.senderPeerId }
                        updateCompatibility(OfflineRoomNegotiator.evaluateRoom(localCapabilities, peerCapabilities.values))
                        recomputeAllDevicesOnlineLocked()
                    } else {
                        val prevCompat = _compatibility.value
                        incompatiblePeerIds.remove(envelope.senderPeerId)
                        peerCapabilities[envelope.senderPeerId] = peerCaps
                        if (!peerCaps.supportedFeatures.contains(OfflineRoomFeature.ONLINE_STREAM_SYNC)) {
                            peerOnlineStatus[envelope.senderPeerId] = false
                        } else if (msg.offlineMode != null && msg.networkAvailable != null) {
                            peerOnlineStatus[envelope.senderPeerId] = !msg.offlineMode && msg.networkAvailable
                        }
                        newCompat = OfflineRoomNegotiator.evaluateRoom(localCapabilities, peerCapabilities.values)
                        updateCompatibility(newCompat)
                        recomputeAllDevicesOnlineLocked()
                        if (newCompat != prevCompat) {
                            peersToNotifyCompat = peerCapabilities.keys
                                .filter { peerId -> peerId != envelope.senderPeerId }
                        }
                        if (msg.seq == 1L) {
                            peerSyncedQueueVersion.remove(envelope.senderPeerId)
                            peerSyncedPermissionsVersion.remove(envelope.senderPeerId)
                            peerSyncedDjSettingsVersion.remove(envelope.senderPeerId)
                            peerSyncedTrackCommandId.remove(envelope.senderPeerId)
                            peerSentLoadHasTransferPath.remove(envelope.senderPeerId)
                        }
                        val snapshot = _queueState.value
                        if (newCompat.supports(OfflineRoomFeature.QUEUE_SYNC) &&
                            hasQueueContent(snapshot) &&
                            peerSyncedQueueVersion[envelope.senderPeerId] != queueSnapshotVersion
                        ) {
                            peerSyncedQueueVersion[envelope.senderPeerId] = queueSnapshotVersion
                            queueSyncToSend = SyncMessage.QueueSync(
                                protocolVersion = localCapabilities.roomVersion,
                                seq = nextSeq(),
                                queueState = snapshot,
                            )
                        }
                        if (newCompat.supports(OfflineRoomFeature.GUEST_ACTIONS) &&
                            peerSyncedPermissionsVersion[envelope.senderPeerId] != permissionsVersion
                        ) {
                            peerSyncedPermissionsVersion[envelope.senderPeerId] = permissionsVersion
                            permissionsSyncToSend = SyncMessage.GuestPermissionsSync(
                                protocolVersion = localCapabilities.roomVersion,
                                seq = nextSeq(),
                                permissions = _guestPermissions.value,
                            )
                        }
                        val activeDj = _roomDjSettings.value
                        if (newCompat.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) &&
                            activeDj != null &&
                            peerSyncedDjSettingsVersion[envelope.senderPeerId] != djSettingsVersion
                        ) {
                            peerSyncedDjSettingsVersion[envelope.senderPeerId] = djSettingsVersion
                            djSettingsSyncToSend = SyncMessage.DjSettingsSync(
                                protocolVersion = localCapabilities.roomVersion,
                                seq = nextSeq(),
                                djSettings = activeDj,
                            )
                        }
                        val activeTrackMsg = lastLoadTrackMessage
                        if (activeTrackMsg != null &&
                            peerSyncedTrackCommandId[envelope.senderPeerId] != activeTrackMsg.commandId &&
                            activeLoadCommandId != activeTrackMsg.commandId &&
                            scheduledPlayJob?.isActive != true
                        ) {
                            val peerCanStreamOnline = peerOnlineStatus[envelope.senderPeerId] ?: _allDevicesOnline.value
                            val allOnline = _allDevicesOnline.value &&
                                newCompat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
                            if ((!peerCanStreamOnline || !allOnline) && activeTrackMsg.transferPath.isNullOrBlank()) {
                                needsLazyTransferTrackId = activeTrackMsg.trackId
                                expectedCatchupCmdId = activeTrackMsg.commandId
                            } else {
                                peerSyncedTrackCommandId[envelope.senderPeerId] = activeTrackMsg.commandId
                                val catchupCmdId = "catchup-${activeTrackMsg.commandId}-${envelope.senderPeerId}"
                                catchupCommandIds[catchupCmdId] = envelope.senderPeerId
                                val currentPosMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                                val stripTransfer = peerCanStreamOnline && allOnline
                                val effectiveTransferPath = if (stripTransfer) null else activeTrackMsg.transferPath
                                val effectiveFileSize = if (stripTransfer) 0L else activeTrackMsg.fileSizeBytes
                                peerSentLoadHasTransferPath[envelope.senderPeerId] = !effectiveTransferPath.isNullOrBlank()
                                catchupLoadToSend = activeTrackMsg.copy(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    commandId = catchupCmdId,
                                    startPositionMs = currentPosMs,
                                    transferPath = effectiveTransferPath,
                                    fileSizeBytes = effectiveFileSize,
                                    isTransition = false,
                                    transitionDurationMs = 0L,
                                    transitionDjMode = false,
                                    autoPlayOnReady = false,
                                )
                            }
                        }
                    }
                }
                val rejectedReason = rejectionReason
                if (rejectedReason != null) {
                    transport.send(
                        SyncMessage.Pong(
                            protocolVersion = localCapabilities.roomVersion,
                            seq = msg.seq,
                            clientSendMonoMs = msg.clientSendMonoMs,
                            hostRecvMonoMs = envelope.receivedLocalMonoMs,
                            hostSendMonoMs = clock.nowMs(),
                            minCompatibleVersion = localCapabilities.minCompatibleVersion,
                            compatibilityTag = localCapabilities.compatibilityTag,
                            supportedFeatures = localCapabilities.wireFeatureCodes(),
                            incompatibleReason = rejectedReason.name,
                        ),
                        targetPeerId = envelope.senderPeerId,
                    )
                    transport.disconnectPeer(
                        peerId = envelope.senderPeerId,
                        reason = "Incompatible room version (${rejectedReason.name})",
                    )
                    return
                }
                transport.send(
                    SyncMessage.Pong(
                        protocolVersion = localCapabilities.roomVersion,
                        seq = msg.seq,
                        clientSendMonoMs = msg.clientSendMonoMs,
                        hostRecvMonoMs = envelope.receivedLocalMonoMs,
                        hostSendMonoMs = clock.nowMs(),
                        minCompatibleVersion = localCapabilities.minCompatibleVersion,
                        compatibilityTag = localCapabilities.compatibilityTag,
                        supportedFeatures = localCapabilities.wireFeatureCodes(),
                        negotiatedVersion = newCompat.effectiveVersion,
                        negotiatedFeatures = OfflineRoomFeature.encodeWireCodes(newCompat.activeFeatures),
                    ),
                    targetPeerId = envelope.senderPeerId,
                )
                if (peersToNotifyCompat.isNotEmpty()) {
                    val compatSync = SyncMessage.RoomCompatibilitySync(
                        protocolVersion = localCapabilities.roomVersion,
                        seq = nextSeq(),
                        hostVersion = localCapabilities.roomVersion,
                        hostMinCompatibleVersion = localCapabilities.minCompatibleVersion,
                        hostCompatibilityTag = localCapabilities.compatibilityTag,
                        effectiveVersion = newCompat.effectiveVersion,
                        activeFeatures = OfflineRoomFeature.encodeWireCodes(newCompat.activeFeatures),
                    )
                    for (otherPeerId in peersToNotifyCompat) {
                        transport.send(compatSync, targetPeerId = otherPeerId)
                    }
                }
                queueSyncToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
                permissionsSyncToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
                djSettingsSyncToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
                val lazyTrackId = needsLazyTransferTrackId
                if (lazyTrackId != null) {
                    val lazyTransfer = ensureHostTrackTransferPath?.invoke(lazyTrackId)
                    syncMapMutex.withLock {
                        val activeTrackMsg = lastLoadTrackMessage
                        if (activeTrackMsg != null &&
                            activeTrackMsg.commandId == expectedCatchupCmdId &&
                            peerSyncedTrackCommandId[envelope.senderPeerId] != activeTrackMsg.commandId &&
                            activeLoadCommandId != activeTrackMsg.commandId &&
                            scheduledPlayJob?.isActive != true
                        ) {
                            val updatedActiveMsg = if (lazyTransfer != null && activeTrackMsg.transferPath.isNullOrBlank()) {
                                activeTrackMsg.copy(
                                    transferPath = lazyTransfer.first,
                                    fileSizeBytes = lazyTransfer.second,
                                ).also { lastLoadTrackMessage = it }
                            } else {
                                activeTrackMsg
                            }
                            val peerCanStreamOnline = peerOnlineStatus[envelope.senderPeerId] ?: _allDevicesOnline.value
                            val allOnline = _allDevicesOnline.value &&
                                _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
                            val stripTransfer = peerCanStreamOnline && allOnline
                            val effectiveTransferPath = if (stripTransfer) null else updatedActiveMsg.transferPath
                            val effectiveFileSize = if (stripTransfer) 0L else updatedActiveMsg.fileSizeBytes
                            peerSyncedTrackCommandId[envelope.senderPeerId] = updatedActiveMsg.commandId
                            peerSentLoadHasTransferPath[envelope.senderPeerId] = !effectiveTransferPath.isNullOrBlank()
                            val catchupCmdId = "catchup-${updatedActiveMsg.commandId}-${envelope.senderPeerId}"
                            catchupCommandIds[catchupCmdId] = envelope.senderPeerId
                            val currentPosMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                            catchupLoadToSend = updatedActiveMsg.copy(
                                protocolVersion = localCapabilities.roomVersion,
                                seq = nextSeq(),
                                commandId = catchupCmdId,
                                startPositionMs = currentPosMs,
                                transferPath = effectiveTransferPath,
                                fileSizeBytes = effectiveFileSize,
                                isTransition = false,
                                transitionDurationMs = 0L,
                                transitionDjMode = false,
                                autoPlayOnReady = false,
                            )
                        }
                    }
                }
                catchupLoadToSend?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
            }
            is SyncMessage.PeerStatus -> {
                var currentLoadForLazyTransfer: SyncMessage.LoadTrack? = null
                var hadKnownStatus = false
                syncMapMutex.withLock {
                    hadKnownStatus = peerOnlineStatus.containsKey(envelope.senderPeerId)
                    peerOnlineStatus[envelope.senderPeerId] = msg.canStreamOnline
                    recomputeAllDevicesOnlineLocked()
                    if (!msg.canStreamOnline) {
                        val activeMsg = lastLoadTrackMessage
                        if (activeMsg != null && activeMsg.transferPath.isNullOrBlank()) {
                            currentLoadForLazyTransfer = activeMsg
                        }
                    }
                }
                val lazyTarget = currentLoadForLazyTransfer
                val resolvedLazy = if (lazyTarget != null) {
                    ensureHostTrackTransferPath?.invoke(lazyTarget.trackId)
                } else {
                    null
                }
                var updatedCatchupLoad: SyncMessage.LoadTrack? = null
                if (!msg.canStreamOnline) {
                    syncMapMutex.withLock {
                        val activeMsg = lastLoadTrackMessage
                        if (activeMsg != null) {
                            val effectiveMsg = if (resolvedLazy != null &&
                                activeMsg.commandId == lazyTarget?.commandId &&
                                activeMsg.transferPath.isNullOrBlank()
                            ) {
                                activeMsg.copy(
                                    transferPath = resolvedLazy.first,
                                    fileSizeBytes = resolvedLazy.second,
                                ).also { lastLoadTrackMessage = it }
                            } else {
                                activeMsg
                            }
                            val alreadySyncedSameCmdWithoutTransfer =
                                peerSyncedTrackCommandId[envelope.senderPeerId] == effectiveMsg.commandId &&
                                    peerSentLoadHasTransferPath[envelope.senderPeerId] == false
                            val knownPeerReceivedBroadcastWithoutTransfer =
                                hadKnownStatus && peerSentLoadHasTransferPath[envelope.senderPeerId] != true
                            if (!effectiveMsg.transferPath.isNullOrBlank() &&
                                (alreadySyncedSameCmdWithoutTransfer || knownPeerReceivedBroadcastWithoutTransfer)
                            ) {
                                peerSyncedTrackCommandId[envelope.senderPeerId] = effectiveMsg.commandId
                                peerSentLoadHasTransferPath[envelope.senderPeerId] = true
                                val catchupCmdId = "catchup-${effectiveMsg.commandId}-${envelope.senderPeerId}-${nextSeq()}"
                                catchupCommandIds[catchupCmdId] = envelope.senderPeerId
                                val currentPosMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                                updatedCatchupLoad = effectiveMsg.copy(
                                    seq = nextSeq(),
                                    commandId = catchupCmdId,
                                    startPositionMs = currentPosMs,
                                    isTransition = false,
                                    transitionDurationMs = 0L,
                                    transitionDjMode = false,
                                    autoPlayOnReady = false,
                                )
                            }
                        }
                    }
                }
                updatedCatchupLoad?.let { transport.send(it, targetPeerId = envelope.senderPeerId) }
            }
            is SyncMessage.Ready -> {
                var catchupPeerId: String? = null
                var catchupTrackMatches = false
                var matchedActiveLoad = false
                var matchedNonBarrierPeerReady = false
                var senderCapabilities: OfflineRoomCapabilities? = null
                var roomCompatSnapshot: RoomNegotiatedCompatibility
                var lastLoadAutoPlay = false
                syncMapMutex.withLock {
                    roomCompatSnapshot = _compatibility.value
                    senderCapabilities = peerCapabilities[envelope.senderPeerId]
                    lastLoadAutoPlay = lastLoadTrackMessage?.autoPlayOnReady == true
                    val removedPeer = catchupCommandIds.remove(msg.commandId)
                    if (removedPeer != null) {
                        catchupPeerId = removedPeer
                        catchupTrackMatches = lastLoadTrackMessage?.trackId == msg.trackId
                    } else if (msg.commandId == activeLoadCommandId && msg.trackId == activeLoadTrackId) {
                        peerSyncedTrackCommandId[envelope.senderPeerId] = msg.commandId
                        peerSentLoadHasTransferPath[envelope.senderPeerId] = !(lastLoadTrackMessage?.transferPath.isNullOrBlank())
                        matchedActiveLoad = true
                    } else if (msg.commandId == lastLoadTrackMessage?.commandId &&
                        msg.trackId == lastLoadTrackMessage?.trackId
                    ) {
                        peerSyncedTrackCommandId[envelope.senderPeerId] = msg.commandId
                        peerSentLoadHasTransferPath[envelope.senderPeerId] = !(lastLoadTrackMessage?.transferPath.isNullOrBlank())
                        matchedNonBarrierPeerReady = activeLoadCommandId == null
                    }
                }
                val resolvedCatchupPeer = catchupPeerId
                if (resolvedCatchupPeer != null) {
                    if (catchupTrackMatches) {
                        val isScheduledPlayActive = scheduledPlayJob?.isActive == true
                        val isHostPlayingOrScheduled = _state.value.phase == SyncSessionPhase.PLAYING ||
                            audioPlayer.state.value.status == PlaybackStatus.Playing ||
                            isScheduledPlayActive
                        if (isHostPlayingOrScheduled) {
                            val hostNowMs = clock.nowMs()
                            val posNowMs = audioPlayer.exactPositionMs().coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.ScheduledPlay(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    commandId = "catchup-play-${nextSeq()}",
                                    trackId = msg.trackId,
                                    targetHostMonoMs = hostNowMs + CATCHUP_PLAY_LEAD_TIME_MS,
                                    startPositionMs = posNowMs + CATCHUP_PLAY_LEAD_TIME_MS,
                                ),
                                targetPeerId = resolvedCatchupPeer,
                            )
                        } else if (!isScheduledPlayActive && activeLoadCommandId == null) {
                            val posMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.Pause(
                                    protocolVersion = localCapabilities.roomVersion,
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
                } else if (matchedNonBarrierPeerReady) {
                    val peerSupportsAutoPlay = senderCapabilities?.supportedFeatures?.contains(
                        OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC,
                    ) == true
                    val needsFollowupPlayOrPause = !peerSupportsAutoPlay ||
                        !roomCompatSnapshot.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) ||
                        !lastLoadAutoPlay
                    if (needsFollowupPlayOrPause) {
                        val isScheduledPlayActive = scheduledPlayJob?.isActive == true
                        val isHostPlayingOrScheduled = _state.value.phase == SyncSessionPhase.PLAYING ||
                            audioPlayer.state.value.status == PlaybackStatus.Playing ||
                            isScheduledPlayActive
                        if (isHostPlayingOrScheduled) {
                            val hostNowMs = clock.nowMs()
                            val posNowMs = audioPlayer.exactPositionMs().coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.ScheduledPlay(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    commandId = "attach-play-${nextSeq()}",
                                    trackId = msg.trackId,
                                    targetHostMonoMs = hostNowMs + ATTACH_PLAY_LEAD_TIME_MS,
                                    startPositionMs = posNowMs + ATTACH_PLAY_LEAD_TIME_MS,
                                ),
                                targetPeerId = envelope.senderPeerId,
                            )
                        } else if (_state.value.phase == SyncSessionPhase.PAUSED &&
                            !isScheduledPlayActive &&
                            activeLoadCommandId == null
                        ) {
                            val posMs = (pendingStartPositionMs ?: audioPlayer.exactPositionMs()).coerceAtLeast(0L)
                            transport.send(
                                SyncMessage.Pause(
                                    protocolVersion = localCapabilities.roomVersion,
                                    seq = nextSeq(),
                                    trackId = msg.trackId,
                                    positionMs = posMs,
                                    hostMonoMs = clock.nowMs(),
                                ),
                                targetPeerId = envelope.senderPeerId,
                            )
                        }
                    }
                }
            }
            is SyncMessage.NextTrackReady -> {
                if (msg.commandId == activePreloadCommandId && msg.trackId == activePreloadTrackId) {
                    _state.update { it.copy(nextTrackReadyPeers = it.nextTrackReadyPeers + msg.peerId) }
                }
            }
            is SyncMessage.GuestActionRequest -> {
                if (_compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)) {
                    _incomingGuestRequests.emit(
                        IncomingGuestActionRequest(
                            senderPeerId = envelope.senderPeerId,
                            request = msg,
                        ),
                    )
                }
            }
            else -> Unit
        }
    }

    private suspend fun handleGuestIncoming(envelope: IncomingSyncEnvelope) {
        if (operationsCancelled) return
        when (val msg = envelope.message) {
            is SyncMessage.Pong -> {
                handleGuestPong(msg)
            }
            is SyncMessage.RoomCompatibilitySync -> {
                handleGuestRoomCompatibilitySync(msg)
            }
            is SyncMessage.LoadTrack -> {
                lastControlSeq = maxOf(lastControlSeq, msg.seq)
                lastControlHostMonoMs = Long.MIN_VALUE
                guestSeekJob?.cancel()
                guestSeekJob = null
                guestPauseJob?.cancel()
                guestPauseJob = null
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                guestLoadJob?.cancel()
                guestLoadJob = engineScope.launch {
                    handleGuestLoadTrack(msg)
                }
            }
            is SyncMessage.ScheduledPlay -> {
                lastControlSeq = maxOf(lastControlSeq, msg.seq)
                lastControlHostMonoMs = maxOf(lastControlHostMonoMs, msg.targetHostMonoMs)
                guestSeekJob?.cancel()
                guestSeekJob = null
                guestPauseJob?.cancel()
                guestPauseJob = null
                scheduledPlayJob?.cancel()
                scheduledPlayJob = engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestScheduledPlay(msg)
                }
            }
            is SyncMessage.Pause -> {
                lastControlSeq = maxOf(lastControlSeq, msg.seq)
                lastControlHostMonoMs = maxOf(lastControlHostMonoMs, msg.hostMonoMs)
                guestPauseJob?.cancel()
                guestSeekJob?.cancel()
                guestSeekJob = null
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                guestPauseJob = engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestPause(msg)
                }
            }
            is SyncMessage.Seek -> {
                lastControlSeq = maxOf(lastControlSeq, msg.seq)
                lastControlHostMonoMs = maxOf(lastControlHostMonoMs, msg.targetHostMonoMs)
                guestSeekJob?.cancel()
                guestPauseJob?.cancel()
                guestPauseJob = null
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                guestSeekJob = engineScope.launch {
                    guestLoadJob?.join()
                    handleGuestSeek(msg)
                }
            }
            is SyncMessage.Heartbeat -> {
                handleGuestHeartbeat(envelope, msg)
            }
            is SyncMessage.QueueSync -> {
                if (_compatibility.value.supports(OfflineRoomFeature.QUEUE_SYNC)) {
                    _queueState.value = msg.queueState
                }
            }
            is SyncMessage.PreloadNextTrack -> {
                if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
                    guestPreloadJob?.cancel()
                    guestPreloadJob = engineScope.launch {
                        handleGuestPreloadNextTrack(msg)
                    }
                }
            }
            is SyncMessage.ScheduleTransition -> {
                if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
                    handleGuestScheduleTransition(msg)
                }
            }
            is SyncMessage.CancelTransition -> {
                if (_compatibility.value.supports(OfflineRoomFeature.SCHEDULED_TRANSITIONS)) {
                    handleGuestCancelTransition(msg)
                }
            }
            is SyncMessage.GuestPermissionsSync -> {
                if (_compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)) {
                    _guestPermissions.value = msg.permissions
                }
            }
            is SyncMessage.DjSettingsSync -> {
                if (_compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)) {
                    _roomDjSettings.value = msg.djSettings
                }
            }
            is SyncMessage.GuestActionResponse -> {
                if (_compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)) {
                    _guestActionResponses.tryEmit(msg)
                }
            }
            is SyncMessage.Ping,
            is SyncMessage.Ready,
            is SyncMessage.NextTrackReady,
            is SyncMessage.GuestActionRequest,
            is SyncMessage.PeerStatus -> Unit
        }
    }

    private suspend fun handleGuestPong(msg: SyncMessage.Pong) {
        val hostCaps = OfflineRoomVersion.resolvePeerCapabilities(
            roomVersion = msg.protocolVersion,
            minCompatibleVersion = msg.minCompatibleVersion,
            compatibilityTag = msg.compatibilityTag,
            supportedFeatureCodes = msg.supportedFeatures,
            assumeLegacyUnversionedWhenMissingMetadata = true,
        )
        val pairResult = OfflineRoomNegotiator.evaluatePair(localCapabilities, hostCaps)
        val explicitReason = when (msg.incompatibleReason) {
            RoomIncompatibilityReason.LOCAL_TOO_OLD.name -> RoomIncompatibilityReason.REMOTE_TOO_OLD
            RoomIncompatibilityReason.REMOTE_TOO_OLD.name -> RoomIncompatibilityReason.LOCAL_TOO_OLD
            RoomIncompatibilityReason.MISSING_CORE_FEATURE.name -> RoomIncompatibilityReason.MISSING_CORE_FEATURE
            else -> null
        }
        if (explicitReason != null || !pairResult.isCompatible) {
            val reason = explicitReason ?: pairResult.incompatibilityReason ?: RoomIncompatibilityReason.REMOTE_TOO_OLD
            val incompatibleCompat = if (!pairResult.isCompatible) {
                pairResult
            } else {
                RoomNegotiatedCompatibility(
                    localVersion = localCapabilities.roomVersion,
                    localMinCompatibleVersion = localCapabilities.minCompatibleVersion,
                    localCompatibilityTag = localCapabilities.compatibilityTag,
                    effectiveVersion = minOf(localCapabilities.roomVersion, hostCaps.roomVersion),
                    remoteMinVersion = hostCaps.roomVersion,
                    remoteMaxVersion = hostCaps.roomVersion,
                    remoteCompatibilityTag = hostCaps.compatibilityTag,
                    activeFeatures = emptySet(),
                    restrictedFeatures = localCapabilities.supportedFeatures,
                    status = RoomCompatibilityStatus.INCOMPATIBLE,
                    incompatibilityReason = reason,
                    incompatiblePeerVersion = hostCaps.roomVersion,
                    incompatiblePeerMinVersion = hostCaps.minCompatibleVersion,
                )
            }
            hostCapabilitiesForGuest = hostCaps
            guestRejectedByIncompatibleHost = true
            updateCompatibility(incompatibleCompat)
            _roomDjSettings.value = null
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = buildIncompatibilityErrorMessage(incompatibleCompat),
                )
            }
            val pending = guestPongReceivedDeferred
            pending?.complete(Unit)
            if (pending == null) {
                runCatching { transport.stop() }
            }
            return
        }

        hostCapabilitiesForGuest = hostCaps
        val negotiated = OfflineRoomNegotiator.applyHostRoomRestriction(
            local = localCapabilities,
            host = hostCaps,
            roomEffectiveVersion = msg.negotiatedVersion,
            roomActiveFeatureCodes = msg.negotiatedFeatures,
        )
        if (!negotiated.isCompatible) {
            guestRejectedByIncompatibleHost = true
            updateCompatibility(negotiated)
            _roomDjSettings.value = null
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = buildIncompatibilityErrorMessage(negotiated),
                )
            }
            val pending = guestPongReceivedDeferred
            pending?.complete(Unit)
            if (pending == null) {
                runCatching { transport.stop() }
            }
            return
        }

        updateCompatibility(negotiated)
        if (!negotiated.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)) {
            _roomDjSettings.value = null
        }
        if (!negotiated.supports(OfflineRoomFeature.QUEUE_SYNC)) {
            _queueState.value = RoomQueueState()
        }
        guestPongReceivedDeferred?.complete(Unit)
    }

    private suspend fun handleGuestRoomCompatibilitySync(msg: SyncMessage.RoomCompatibilitySync) {
        val prevCompat = _compatibility.value
        val existingHost = hostCapabilitiesForGuest
        val hostCaps = if (existingHost != null &&
            existingHost.roomVersion == msg.hostVersion &&
            existingHost.minCompatibleVersion == msg.hostMinCompatibleVersion &&
            existingHost.compatibilityTag == msg.hostCompatibilityTag
        ) {
            existingHost
        } else {
            OfflineRoomVersion.resolvePeerCapabilities(
                roomVersion = msg.hostVersion,
                minCompatibleVersion = msg.hostMinCompatibleVersion,
                compatibilityTag = msg.hostCompatibilityTag,
            )
        }
        hostCapabilitiesForGuest = hostCaps
        val negotiated = OfflineRoomNegotiator.applyHostRoomRestriction(
            local = localCapabilities,
            host = hostCaps,
            roomEffectiveVersion = msg.effectiveVersion,
            roomActiveFeatureCodes = msg.activeFeatures,
        )
        updateCompatibility(negotiated)
        if (!negotiated.isCompatible) {
            guestRejectedByIncompatibleHost = true
            _roomDjSettings.value = null
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = buildIncompatibilityErrorMessage(negotiated),
                )
            }
            runCatching { transport.stop() }
            return
        }
        if (!negotiated.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)) {
            _roomDjSettings.value = null
        }
        if (!negotiated.supports(OfflineRoomFeature.QUEUE_SYNC)) {
            _queueState.value = RoomQueueState()
        }
        val wasOnlineSupported = prevCompat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        val nowOnlineSupported = negotiated.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        if (!wasOnlineSupported && nowOnlineSupported) {
            sendGuestPeerStatus()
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
            audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
        }
        val prevTrackId = _state.value.currentTrack?.trackId
        val wasPlayingOtherTrack = (_state.value.phase == SyncSessionPhase.PLAYING ||
            audioPlayer.state.value.status == PlaybackStatus.Playing) &&
            prevTrackId != null &&
            prevTrackId != msg.trackId
        val resolveStartMs = clock.nowMs()
        localTransitionUntilMonoMs = 0L
        localTransitionClearJob?.cancel()
        localTransitionClearJob = null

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
                activeTransitionEvent = null,
                preloadedNextTrackId = null,
                nextTrackReadyPeers = emptySet(),
                errorMessage = null,
            )
        }

        val pendingPong = guestPongReceivedDeferred
        if (pendingPong != null && !pendingPong.isCompleted) {
            withTimeoutOrNull(1_000L) { pendingPong.await() }
        }
        if (guestRejectedByIncompatibleHost || !_compatibility.value.isCompatible) {
            return
        }

        val resolved = try {
            trackResolver.resolveTrack(track, SyncRole.GUEST)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = err.message?.takeIf { it.isNotBlank() }
                        ?: "Guest failed to load track (${err::class.simpleName})",
                )
            }
            return
        }
        _state.update { it.copy(activeTrackSource = resolved.source) }
        val expectFlac = if (resolved.source == TrackReadySource.DOWNLOADED_FROM_HOST) {
            resolved.expectFlac || track.audioExtension.equals("flac", ignoreCase = true)
        } else {
            resolved.expectFlac
        }

        if (msg.isTransition &&
            wasPlayingOtherTrack &&
            _compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)
        ) {
            val activeDj = _roomDjSettings.value
            if (activeDj != null && (activeDj.djMix || activeDj.crossfade || msg.transitionDjMode)) {
                val useDjMode = activeDj.djMix || msg.transitionDjMode
                val fadeSec = if (msg.transitionDurationMs > 0L) {
                    msg.transitionDurationMs / 1000f
                } else if (useDjMode) {
                    activeDj.djSettings.effectiveDurationSec()
                } else {
                    activeDj.crossfadeSecs.toFloat()
                }.coerceAtLeast(0.5f)
                val elapsedResolveMs = (clock.nowMs() - resolveStartMs).coerceAtLeast(0L)
                val seekToSec = ((msg.startPositionMs + elapsedResolveMs) / 1000f).coerceAtLeast(0f)
                if (operationsCancelled) return
                audioPlayer.crossfadeTo(
                    url = resolved.localUrlOrPath,
                    userAgent = resolved.userAgent,
                    expectFlac = expectFlac,
                    durationSec = fadeSec,
                    djMode = useDjMode,
                    djSettings = activeDj.djSettings.sanitized(),
                    seekToSec = seekToSec,
                    outgoingBpm = null,
                )
                val fadeMs = (fadeSec * 1000f).toLong().coerceAtLeast(500L)
                driftController.reset()
                driftGraceUntilMonoMs = maxOf(driftGraceUntilMonoMs, clock.nowMs() + fadeMs + 800L)
                localTransitionUntilMonoMs = clock.nowMs() + fadeMs + 300L
                val transitionEvent = SyncGuestTransitionEvent(
                    eventId = ++guestTransitionEventCounter,
                    fromTrackId = prevTrackId,
                    toTrackId = msg.trackId,
                    durationMs = fadeMs,
                    isDjMode = useDjMode,
                )
                if (!clockSynchronizer.snapshot.value.isSynced) {
                    withTimeoutOrNull(CLOCK_SYNC_WAIT_TIMEOUT_MS) {
                        clockSynchronizer.snapshot.first { it.isSynced }
                    }
                }
                _state.update {
                    it.copy(
                        phase = SyncSessionPhase.PLAYING,
                        isTransitionActive = true,
                        activeTransitionEvent = transitionEvent,
                    )
                }
                localTransitionClearJob?.cancel()
                localTransitionClearJob = engineScope.launch {
                    delay(fadeMs)
                    _state.update { cur ->
                        if (cur.activeTransitionEvent?.eventId == transitionEvent.eventId) {
                            cur.copy(isTransitionActive = false)
                        } else {
                            cur
                        }
                    }
                }
                sendGuestMessageSafely(
                    SyncMessage.Ready(
                        protocolVersion = localCapabilities.roomVersion,
                        seq = nextSeq(),
                        commandId = msg.commandId,
                        peerId = localPeerId,
                        trackId = msg.trackId,
                        source = sanitizeReadySourceForWire(resolved.source),
                        bufferedPositionMs = msg.startPositionMs + elapsedResolveMs,
                    ),
                )
                return
            }
        }

        if (operationsCancelled) return
        audioPlayer.load(
            url = resolved.localUrlOrPath,
            userAgent = resolved.userAgent,
            autoPlay = false,
            expectFlac = expectFlac,
        )
        if (!awaitPlayerReady()) {
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    errorMessage = audioPlayer.state.value.error?.takeIf { it.isNotBlank() }
                        ?: "Guest failed to load track (status=${audioPlayer.state.value.status}, buffering=${audioPlayer.state.value.buffering})",
                )
            }
            return
        }

        val targetPosMs = if (msg.autoPlayOnReady) {
            val latencyCompMs = (_state.value.bluetoothLatencyOffsetMs + audioPlayer.estimatedOutputLatencyMs())
                .coerceAtLeast(0L)
            val rawTarget = msg.startPositionMs + (clock.nowMs() - resolveStartMs).coerceAtLeast(0L) + latencyCompMs
            if (track.durationMs > 0L) rawTarget.coerceAtMost(track.durationMs) else rawTarget
        } else {
            msg.startPositionMs
        }
        if (operationsCancelled) return
        if (targetPosMs > 0L) {
            audioPlayer.seekTo(targetPosMs / 1000f)
        }
        if (msg.autoPlayOnReady) {
            if (operationsCancelled) return
            driftController.reset()
            if (audioPlayer.supportsPlaybackRateControl) {
                audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
            }
            driftGraceUntilMonoMs = clock.nowMs() + CONTROL_SETTLE_GRACE_MS
            audioPlayer.play()
        }
        val bufferedPosMs = if (targetPosMs > 0L) targetPosMs else audioPlayer.exactPositionMs()

        if (!clockSynchronizer.snapshot.value.isSynced) {
            withTimeoutOrNull(CLOCK_SYNC_WAIT_TIMEOUT_MS) {
                clockSynchronizer.snapshot.first { it.isSynced }
            }
        }

        if (operationsCancelled) return
        _state.update {
            it.copy(phase = if (msg.autoPlayOnReady) SyncSessionPhase.PLAYING else SyncSessionPhase.READY)
        }
        sendGuestMessageSafely(
            SyncMessage.Ready(
                protocolVersion = localCapabilities.roomVersion,
                seq = nextSeq(),
                commandId = msg.commandId,
                peerId = localPeerId,
                trackId = msg.trackId,
                source = sanitizeReadySourceForWire(resolved.source),
                bufferedPositionMs = bufferedPosMs,
            ),
        )
    }

    private suspend fun handleGuestScheduledPlay(msg: SyncMessage.ScheduledPlay) {
        if (operationsCancelled) return
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        driftController.reset()
        if (audioPlayer.supportsPlaybackRateControl) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
        }

        if (!clockSynchronizer.snapshot.value.isSynced) {
            withTimeoutOrNull(CLOCK_SYNC_WAIT_TIMEOUT_MS) {
                clockSynchronizer.snapshot.first { it.isSynced }
            }
        }

        val targetLocalMonoMs = clockSynchronizer.hostToLocalMs(msg.targetHostMonoMs) -
            _state.value.bluetoothLatencyOffsetMs -
            audioPlayer.estimatedOutputLatencyMs()
        val remainingMs = targetLocalMonoMs - clock.nowMs()
        if (remainingMs > 0L) {
            if (audioPlayer.state.value.status == PlaybackStatus.Playing) {
                audioPlayer.pause()
            }
            if (abs(audioPlayer.exactPositionMs() - msg.startPositionMs) > POSITION_RESEEK_TOLERANCE_MS) {
                audioPlayer.seekTo(msg.startPositionMs / 1000f)
            }
            delay(remainingMs)
        } else {
            val lateMs = (-remainingMs).coerceAtLeast(0L)
            val rawTargetMs = msg.startPositionMs + lateMs
            val compensatedMs = if (currentTrack.durationMs > 0L) {
                rawTargetMs.coerceAtMost(currentTrack.durationMs)
            } else {
                rawTargetMs
            }
            if (abs(audioPlayer.exactPositionMs() - compensatedMs) > POSITION_RESEEK_TOLERANCE_MS) {
                audioPlayer.seekTo(compensatedMs / 1000f)
            }
        }

        if (operationsCancelled) return
        driftGraceUntilMonoMs = clock.nowMs() + CONTROL_SETTLE_GRACE_MS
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

    private fun handleGuestPause(msg: SyncMessage.Pause) {
        if (operationsCancelled) return
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        localTransitionClearJob?.cancel()
        localTransitionClearJob = null
        localTransitionUntilMonoMs = 0L
        audioPlayer.pause()
        if (audioPlayer.supportsPlaybackRateControl && driftController.activeRate != 1.0f) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
        }
        driftController.reset()
        if (abs(audioPlayer.exactPositionMs() - msg.positionMs) > PAUSE_ALIGN_THRESHOLD_MS) {
            audioPlayer.seekTo(msg.positionMs / 1000f)
        }
        _state.update {
            it.copy(
                phase = SyncSessionPhase.PAUSED,
                isTransitionActive = false,
                activeTransitionEvent = null,
                currentPlaybackRate = 1.0f,
                lastDriftMs = 0L,
                lastCorrectionAction = DriftCorrectionAction.None,
            )
        }
    }

    private suspend fun handleGuestSeek(msg: SyncMessage.Seek) {
        if (operationsCancelled) return
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return

        localTransitionClearJob?.cancel()
        localTransitionClearJob = null
        localTransitionUntilMonoMs = 0L
        driftController.reset()
        if (audioPlayer.supportsPlaybackRateControl) {
            audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
        }
        _state.update { it.copy(isTransitionActive = false, activeTransitionEvent = null) }
        val clampedTargetMs = msg.targetPositionMs.coerceAtLeast(0L)

        if (msg.resumeAfterSeek) {
            val targetLocalMonoMs = clockSynchronizer.hostToLocalMs(msg.targetHostMonoMs) -
                _state.value.bluetoothLatencyOffsetMs -
                audioPlayer.estimatedOutputLatencyMs()
            val remainingMs = targetLocalMonoMs - clock.nowMs()
            if (remainingMs > 0L) {
                audioPlayer.pause()
                audioPlayer.seekTo(clampedTargetMs / 1000f)
                delay(remainingMs)
            } else {
                val lateMs = (-remainingMs).coerceAtLeast(0L)
                val compensatedMs = if (currentTrack.durationMs > 0L) {
                    (clampedTargetMs + lateMs).coerceAtMost(currentTrack.durationMs)
                } else {
                    clampedTargetMs + lateMs
                }
                audioPlayer.seekTo(compensatedMs / 1000f)
            }
            if (operationsCancelled) return
            driftGraceUntilMonoMs = clock.nowMs() + CONTROL_SETTLE_GRACE_MS
            audioPlayer.play()
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.PLAYING,
                    isTransitionActive = false,
                    activeTransitionEvent = null,
                    currentPlaybackRate = 1.0f,
                    lastDriftMs = 0L,
                    lastCorrectionAction = DriftCorrectionAction.None,
                )
            }
        } else {
            if (operationsCancelled) return
            audioPlayer.pause()
            audioPlayer.seekTo(clampedTargetMs / 1000f)
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.PAUSED,
                    isTransitionActive = false,
                    activeTransitionEvent = null,
                    currentPlaybackRate = 1.0f,
                    lastDriftMs = 0L,
                    lastCorrectionAction = DriftCorrectionAction.None,
                )
            }
        }
    }

    private fun handleGuestHeartbeat(envelope: IncomingSyncEnvelope, msg: SyncMessage.Heartbeat) {
        if (operationsCancelled) return
        val currentTrack = _state.value.currentTrack ?: return
        if (msg.trackId != currentTrack.trackId) return
        if (msg.seq <= lastControlSeq || msg.hostMonoMs < lastControlHostMonoMs) return
        if (guestLoadJob?.isActive == true ||
            scheduledPlayJob?.isActive == true ||
            guestSeekJob?.isActive == true ||
            guestPauseJob?.isActive == true
        ) {
            return
        }

        if (!msg.isPlaying) {
            if (_state.value.phase == SyncSessionPhase.PLAYING ||
                audioPlayer.state.value.status == PlaybackStatus.Playing
            ) {
                scheduledPlayJob?.cancel()
                scheduledPlayJob = null
                audioPlayer.pause()
                if (audioPlayer.supportsPlaybackRateControl && driftController.activeRate != 1.0f) {
                    audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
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
        if (clock.nowMs() < localTransitionUntilMonoMs) return
        if (clock.nowMs() < driftGraceUntilMonoMs) return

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
            fallbackHardSeekThresholdMs = audioPlayer.recommendedFallbackHardSeekThresholdMs,
        )

        when (action) {
            DriftCorrectionAction.None -> Unit
            is DriftCorrectionAction.AdjustRate -> {
                audioPlayer.setPlaybackRate(action.rate, preservePitch = DRIFT_PRESERVE_PITCH)
            }
            is DriftCorrectionAction.HardSeek -> {
                if (audioPlayer.supportsPlaybackRateControl && previousRate != 1.0f) {
                    audioPlayer.setPlaybackRate(1.0f, preservePitch = DRIFT_PRESERVE_PITCH)
                }
                audioPlayer.seekTo(action.targetPositionMs / 1000f)
                driftGraceUntilMonoMs = clock.nowMs() + HARD_SEEK_SETTLE_GRACE_MS
                driftController.reset(preserveHardSeekCooldown = true)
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
        if (operationsCancelled) return
        val resolved = try {
            trackResolver.resolveTrack(msg.nextTrack, SyncRole.GUEST)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            return
        }
        if (operationsCancelled) return
        val expectFlac = if (resolved.source == TrackReadySource.DOWNLOADED_FROM_HOST) {
            resolved.expectFlac || msg.nextTrack.audioExtension.equals("flac", ignoreCase = true)
        } else {
            resolved.expectFlac
        }
        preloadedNextTrack = msg.nextTrack
        preloadedNextTrackUrl = resolved.localUrlOrPath
        preloadedNextExpectFlac = expectFlac
        preloadedNextUserAgent = resolved.userAgent
        _state.update { it.copy(preloadedNextTrackId = msg.nextTrack.trackId) }
        if (audioPlayer.supportsSyncDualDeck) {
            audioPlayer.prepareSyncDeckB(
                url = resolved.localUrlOrPath,
                cueInSec = msg.cueInMs.coerceAtLeast(0L) / 1000f,
                expectFlac = expectFlac,
            )
        }
        sendGuestMessageSafely(
            SyncMessage.NextTrackReady(
                protocolVersion = localCapabilities.roomVersion,
                seq = nextSeq(),
                commandId = msg.commandId,
                peerId = localPeerId,
                trackId = msg.nextTrack.trackId,
                source = sanitizeReadySourceForWire(resolved.source),
            ),
        )
    }

    private suspend fun sendGuestMessageSafely(message: SyncMessage) {
        if (operationsCancelled) return
        try {
            transport.send(message)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Transport closed/disconnected concurrently while leaving or shutting down room.
        }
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
        localTransitionClearJob?.cancel()
        localTransitionClearJob = null
        _state.update { it.copy(isTransitionActive = false, activeTransitionEvent = null) }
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

            val transitionEvent = SyncGuestTransitionEvent(
                eventId = ++guestTransitionEventCounter,
                fromTrackId = params.fromTrackId,
                toTrackId = params.toTrackId,
                durationMs = params.durationMs,
                isDjMode = _queueState.value.transitionMode == SyncTransitionMode.DJ_MIX,
            )
            _state.update { it.copy(activeTransitionEvent = transitionEvent) }

            if (operationsCancelled) return
            if (!audioPlayer.supportsSyncDualDeck) {
                val fallbackUrl = preloadedNextTrackUrl
                if (fallbackUrl != null) {
                    audioPlayer.load(
                        url = fallbackUrl,
                        userAgent = preloadedNextUserAgent,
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
                while (currentCoroutineContext().isActive && !operationsCancelled) {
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
                if (operationsCancelled) return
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
                            protocolVersion = localCapabilities.roomVersion,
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
            driftController.reset()
            driftGraceUntilMonoMs = clock.nowMs() + CONTROL_SETTLE_GRACE_MS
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
        preloadedNextUserAgent = ""
        activeTransitionParams = null
        transitionDriftMultiplier = 1.0f
    }

    private fun currentLocalConnectivity(): Pair<Boolean, Boolean> =
        if (hasReportedConnectivity) {
            reportedOfflineMode to reportedNetworkAvailable
        } else {
            offlineModeProvider() to networkAvailableProvider()
        }

    private fun updateCompatibility(newCompat: RoomNegotiatedCompatibility) {
        _compatibility.value = newCompat
        _state.update { it.copy(compatibility = newCompat) }
    }

    private fun sanitizeReadySourceForWire(source: TrackReadySource): TrackReadySource {
        if (source != TrackReadySource.ONLINE_STREAM) return source
        val compat = _compatibility.value
        val allowed = if (_state.value.role == SyncRole.GUEST) {
            compat.status != RoomCompatibilityStatus.STANDALONE &&
                compat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        } else {
            compat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        }
        return if (allowed) TrackReadySource.ONLINE_STREAM else TrackReadySource.LOCAL_CACHE
    }

    private suspend fun sendHostBroadcast(message: SyncMessage) {
        val targetPeerIds: List<String>? = syncMapMutex.withLock {
            if (incompatiblePeerIds.isEmpty()) {
                null
            } else {
                peerCapabilities.keys.toList()
            }
        }
        if (targetPeerIds == null) {
            transport.send(message)
        } else {
            for (peerId in targetPeerIds) {
                transport.send(message, targetPeerId = peerId)
            }
        }
    }

    private fun buildIncompatibilityErrorMessage(compat: RoomNegotiatedCompatibility): String =
        when (compat.incompatibilityReason) {
            RoomIncompatibilityReason.LOCAL_TOO_OLD ->
                "Комната создана в более новой версии приложения и несовместима с этим устройством. Обновите приложение"
            RoomIncompatibilityReason.REMOTE_TOO_OLD ->
                "Устройство хоста использует устаревшую версию приложения и несовместимо с этой комнатой"
            RoomIncompatibilityReason.MISSING_CORE_FEATURE ->
                "Устройства не поддерживают базовый протокол воспроизведения"
            null -> "Несовместимая версия комнаты"
        }

    private fun recomputeAllDevicesOnlineLocked() {
        val (offlineMode, networkAvailable) = currentLocalConnectivity()
        val localOnline = !offlineMode && networkAvailable
        val compatSupportsOnline = _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        _allDevicesOnline.value = compatSupportsOnline && localOnline && peerOnlineStatus.values.all { it }
    }

    private suspend fun recomputeAllDevicesOnline() {
        syncMapMutex.withLock {
            recomputeAllDevicesOnlineLocked()
        }
    }

    private suspend fun sendGuestPeerStatus() {
        if (!_compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)) return
        val (offlineMode, networkAvailable) = currentLocalConnectivity()
        runCatching {
            transport.send(
                SyncMessage.PeerStatus(
                    protocolVersion = localCapabilities.roomVersion,
                    seq = nextSeq(),
                    peerId = localPeerId,
                    offlineMode = offlineMode,
                    networkAvailable = networkAvailable,
                ),
            )
        }
    }

    private suspend fun buildHostLoadTrackMessage(
        commandId: String,
        track: SyncTrackMetadata,
        startPositionMs: Long,
        isTransition: Boolean = false,
        transitionDurationMs: Long = 0L,
        transitionDjMode: Boolean = false,
        autoPlayOnReady: Boolean = false,
    ): SyncMessage.LoadTrack {
        val allOnline = _allDevicesOnline.value &&
            _compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
        var effectiveTransferPath = if (allOnline) null else track.transferPath
        var effectiveFileSizeBytes = if (allOnline) 0L else track.fileSizeBytes
        if (!allOnline && effectiveTransferPath.isNullOrBlank()) {
            val resolvedTransfer = ensureHostTrackTransferPath?.invoke(track.trackId)
            if (resolvedTransfer != null) {
                effectiveTransferPath = resolvedTransfer.first
                effectiveFileSizeBytes = resolvedTransfer.second
            }
        }
        val supportsDj = _compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC)
        return SyncMessage.LoadTrack(
            protocolVersion = localCapabilities.roomVersion,
            seq = nextSeq(),
            commandId = commandId,
            trackId = track.trackId,
            title = track.title,
            artists = track.artists,
            durationMs = track.durationMs,
            fileSizeBytes = effectiveFileSizeBytes,
            audioExtension = track.audioExtension,
            contentSha256Prefix = track.contentSha256Prefix,
            transferPath = effectiveTransferPath,
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            coverPath = track.coverUrlOrLocalPath,
            isTransition = if (supportsDj) isTransition else false,
            transitionDurationMs = if (supportsDj) transitionDurationMs.coerceAtLeast(0L) else 0L,
            transitionDjMode = if (supportsDj) transitionDjMode else false,
            autoPlayOnReady = if (supportsDj) autoPlayOnReady else false,
        )
    }

    private fun startHeartbeatLoop(trackId: String) {
        heartbeatJob?.cancel()
        heartbeatJob = engineScope.launch {
            while (isActive && _state.value.phase == SyncSessionPhase.PLAYING) {
                delay(heartbeatIntervalMs)
                if (!isActive || _state.value.phase != SyncSessionPhase.PLAYING) break
                sendHostBroadcast(
                    SyncMessage.Heartbeat(
                        protocolVersion = localCapabilities.roomVersion,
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
        private const val ATTACH_PLAY_LEAD_TIME_MS: Long = 180L
        const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 1_000L
        const val DEFAULT_LOAD_READY_TIMEOUT_MS: Long = 30_000L
        private const val CLOCK_SYNC_WAIT_TIMEOUT_MS: Long = 3_000L
        private const val TRANSITION_FRAME_INTERVAL_MS: Long = 20L
        private const val POSITION_RESEEK_TOLERANCE_MS: Long = 20L
        private const val PAUSE_ALIGN_THRESHOLD_MS: Long = 40L
        private const val HARD_SEEK_SETTLE_GRACE_MS: Long = 1_200L
        private const val CONTROL_SETTLE_GRACE_MS: Long = 1_500L
        // Micro-rate sync drift (<= ±2%) uses pure varispeed resampling rather than speech-oriented
        // WSOLA pitch preservation (Android Sonic, iOS TimeDomain, mpv scaletempo2) to avoid
        // audible buzzing/crackling and live filter-graph reinitialization glitches on music.
        private const val DRIFT_PRESERVE_PITCH: Boolean = false
    }
}
