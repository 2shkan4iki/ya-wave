package com.yawave.app.sync.transport

import com.yawave.app.sync.protocol.SyncMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class TransportKind {
    LOCAL_WIFI_WEBSOCKET,
    LOCAL_BLE,
    REMOTE_RELAY_WEBSOCKET,
}

sealed interface TransportConnectionState {
    data object Disconnected : TransportConnectionState
    data object Connecting : TransportConnectionState
    data class Connected(
        val peerCount: Int,
        val transportKind: TransportKind,
        val connectedPeerIds: Set<String> = emptySet(),
    ) : TransportConnectionState
    data class Reconnecting(val attempt: Int, val reason: String) : TransportConnectionState
    data class Failed(
        val message: String,
        val recoverable: Boolean,
        val hostClosedRoom: Boolean = false,
    ) : TransportConnectionState
}

data class IncomingSyncEnvelope(
    val senderPeerId: String,
    val receivedLocalMonoMs: Long,
    val message: SyncMessage,
)

interface RoomTransport {
    val kind: TransportKind
    val connectionState: StateFlow<TransportConnectionState>
    val incoming: Flow<IncomingSyncEnvelope>

    suspend fun start()
    suspend fun send(message: SyncMessage, targetPeerId: String? = null)
    suspend fun disconnectPeer(peerId: String, reason: String) {}
    suspend fun reconnectIfNeeded() {}
    suspend fun stop()
}
