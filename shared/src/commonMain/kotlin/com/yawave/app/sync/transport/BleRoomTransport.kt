package com.yawave.app.sync.transport

import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.PlatformBleLink
import com.yawave.app.sync.discovery.SYNC_BLE_SERVICE_UUID
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class BleRole {
    HOST,
    GUEST,
}

/**
 * [RoomTransport] implementation over BLE GATT ([TransportKind.LOCAL_BLE]).
 *
 * Uses [BleLinkAdapter] (defaulting to [PlatformBleLink]) so Scenario A sync sessions can run
 * over real BLE on Android/iOS and remain 100% unit-testable in `commonTest`.
 */
class BleRoomTransport(
    private val role: BleRole,
    private val serviceUuid: String = SYNC_BLE_SERVICE_UUID,
    private val handshakePayload: ByteArray? = null,
    private val bleLink: BleLinkAdapter = PlatformBleLink(),
    private val clock: SyncClock = SystemMonotonicSyncClock,
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val alreadyAdvertising: Boolean = false,
    private val sessionToken: String? = null,
) : RoomTransport {
    override val kind: TransportKind = TransportKind.LOCAL_BLE

    private val transportScope = CoroutineScope(
        parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]),
    )
    private val lifecycleMutex = Mutex()
    private val sendMutex = Mutex()
    private val authMutex = Mutex()
    private val authenticatedPeers = HashSet<String>()

    private val _connectionState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
    override val connectionState: StateFlow<TransportConnectionState> = _connectionState.asStateFlow()

    private val _incoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 256)
    override val incoming: Flow<IncomingSyncEnvelope> = _incoming.asSharedFlow()

    private var incomingJob: Job? = null
    private var peerCountJob: Job? = null
    private var started = false
    private var lastHandshakePayload: ByteArray? = null
    private var effectiveGuestSessionToken: String? = null

    override suspend fun start() {
        lifecycleMutex.withLock {
            check(transportScope.isActive) { "BleRoomTransport cannot be restarted after stop()" }
            if (started) return@withLock

            if (!bleLink.isSupported) {
                val failure = UnsupportedOperationException("BLE is not supported on this platform")
                _connectionState.value = TransportConnectionState.Failed(
                    message = failure.message ?: "BLE unsupported",
                    recoverable = false,
                )
                throw failure
            }

            _connectionState.value = TransportConnectionState.Connecting
            startCollectorsLocked()

            when (role) {
                BleRole.HOST -> {
                    if (!alreadyAdvertising) {
                        val payload = handshakePayload ?: ByteArray(0)
                        val advertiseResult = bleLink.startAdvertising(
                            serviceUuid = serviceUuid,
                            handshakePayload = payload,
                        )
                        val err = advertiseResult.exceptionOrNull()
                        if (err != null) {
                            cancelCollectorsLocked()
                            _connectionState.value = TransportConnectionState.Failed(
                                message = err.message ?: "Failed to start BLE GATT server",
                                recoverable = true,
                            )
                            throw err
                        }
                    }
                    started = true
                    _connectionState.value = TransportConnectionState.Connected(
                        peerCount = bleLink.connectedPeerCount.value,
                        transportKind = TransportKind.LOCAL_BLE,
                        connectedPeerIds = bleLink.connectedPeerIds.value,
                    )
                    startPeerCountCollectorLocked()
                }

                BleRole.GUEST -> {
                    val connectResult = bleLink.connectAsCentral(serviceUuid = serviceUuid)
                    val err = connectResult.exceptionOrNull()
                    if (err != null) {
                        cancelCollectorsLocked()
                        _connectionState.value = TransportConnectionState.Failed(
                            message = err.message ?: "Failed to connect over BLE",
                            recoverable = true,
                        )
                        throw err
                    }
                    lastHandshakePayload = connectResult.getOrNull()
                    effectiveGuestSessionToken = sessionToken?.takeIf { it.isNotBlank() }
                        ?: lastHandshakePayload?.let { payload ->
                            runCatching {
                                SyncInvitePayload.fromUri(payload.decodeToString()).sessionToken.takeIf { it.isNotBlank() }
                            }.getOrNull()
                        }
                    started = true
                    _connectionState.value = TransportConnectionState.Connected(
                        peerCount = bleLink.connectedPeerCount.value.coerceAtLeast(1),
                        transportKind = TransportKind.LOCAL_BLE,
                        connectedPeerIds = bleLink.connectedPeerIds.value,
                    )
                    startPeerCountCollectorLocked()
                }
            }
        }
    }

    override suspend fun send(message: SyncMessage, targetPeerId: String?) {
        val outgoing = if (role == BleRole.GUEST &&
            message is SyncMessage.Ping &&
            message.sessionToken.isNullOrBlank() &&
            !effectiveGuestSessionToken.isNullOrBlank()
        ) {
            message.copy(sessionToken = effectiveGuestSessionToken)
        } else {
            message
        }
        val bytes = SyncProtocolCodec.encode(outgoing).encodeToByteArray()
        sendMutex.withLock {
            check(started) { "BleRoomTransport is not started" }
            bleLink.sendGattPacket(bytes = bytes, targetPeerId = targetPeerId)
        }
    }

    override suspend fun stop() {
        lifecycleMutex.withLock {
            started = false
            effectiveGuestSessionToken = null
            authMutex.withLock { authenticatedPeers.clear() }
            cancelCollectorsLocked()
            if (role == BleRole.HOST) {
                runCatching { bleLink.stopAdvertising() }
            }
            runCatching { bleLink.close() }
            _connectionState.value = TransportConnectionState.Disconnected
        }
        transportScope.cancel()
    }

    private fun startCollectorsLocked() {
        cancelCollectorsLocked()
        incomingJob = transportScope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleLink.incomingGattPackets.collect { packet ->
                val raw = runCatching { packet.bytes.decodeToString() }.getOrNull() ?: return@collect
                val decoded = runCatching { SyncProtocolCodec.decode(raw) }.getOrNull() ?: return@collect
                if (role == BleRole.HOST && !sessionToken.isNullOrBlank()) {
                    val authorized = authMutex.withLock {
                        if (packet.senderPeerId in authenticatedPeers) {
                            true
                        } else if (decoded is SyncMessage.Ping &&
                            SessionTokenValidator.constantTimeEquals(sessionToken, decoded.sessionToken)
                        ) {
                            authenticatedPeers.add(packet.senderPeerId)
                            true
                        } else {
                            false
                        }
                    }
                    if (!authorized) return@collect
                }
                val envelopeMessage = if (role == BleRole.HOST && decoded is SyncMessage.Ping && decoded.sessionToken != null) {
                    decoded.copy(sessionToken = null)
                } else {
                    decoded
                }
                _incoming.emit(
                    IncomingSyncEnvelope(
                        senderPeerId = packet.senderPeerId,
                        receivedLocalMonoMs = clock.nowMs(),
                        message = envelopeMessage,
                    ),
                )
            }
        }
    }

    private fun startPeerCountCollectorLocked() {
        peerCountJob?.cancel()
        var guestSawConnectedPeer = bleLink.connectedPeerCount.value > 0
        peerCountJob = transportScope.launch(start = CoroutineStart.UNDISPATCHED) {
            combine(bleLink.connectedPeerCount, bleLink.connectedPeerIds) { count, peerIds ->
                count to peerIds
            }.collect { (count, peerIds) ->
                if (!started) return@collect
                when (role) {
                    BleRole.HOST -> {
                        if (count <= 0) {
                            authMutex.withLock { authenticatedPeers.clear() }
                        } else if (peerIds.isNotEmpty()) {
                            authMutex.withLock { authenticatedPeers.retainAll(peerIds) }
                        }
                        _connectionState.value = TransportConnectionState.Connected(
                            peerCount = count.coerceAtLeast(0),
                            transportKind = TransportKind.LOCAL_BLE,
                            connectedPeerIds = peerIds,
                        )
                    }

                    BleRole.GUEST -> {
                        if (count > 0) {
                            guestSawConnectedPeer = true
                            _connectionState.value = TransportConnectionState.Connected(
                                peerCount = count,
                                transportKind = TransportKind.LOCAL_BLE,
                                connectedPeerIds = peerIds,
                            )
                        } else if (guestSawConnectedPeer) {
                            _connectionState.value = TransportConnectionState.Failed(
                                message = "Хост закрыл комнату",
                                recoverable = false,
                                hostClosedRoom = true,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun cancelCollectorsLocked() {
        incomingJob?.cancel()
        incomingJob = null
        peerCountJob?.cancel()
        peerCountJob = null
    }
}
