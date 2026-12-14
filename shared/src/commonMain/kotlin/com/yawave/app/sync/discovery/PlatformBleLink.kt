package com.yawave.app.sync.discovery

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

const val SYNC_BLE_SERVICE_UUID: String = "7a9b4c10-6d2e-4f8a-9c31-5e8b2a1d4f00"
const val SYNC_BLE_TX_CHAR_UUID: String = "7a9b4c10-6d2e-4f8a-9c31-5e8b2a1d4f01"
const val SYNC_BLE_RX_CHAR_UUID: String = "7a9b4c10-6d2e-4f8a-9c31-5e8b2a1d4f02"
const val SYNC_BLE_HANDSHAKE_CHAR_UUID: String = "7a9b4c10-6d2e-4f8a-9c31-5e8b2a1d4f03"

data class BlePacket(
    val senderPeerId: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BlePacket) return false
        return senderPeerId == other.senderPeerId && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = senderPeerId.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

data class BleDiscoveredPeer(
    val peerId: String,
    val name: String?,
    val handshakePayload: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BleDiscoveredPeer) return false
        if (peerId != other.peerId) return false
        if (name != other.name) return false
        val a = handshakePayload
        val b = other.handshakePayload
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return a.contentEquals(b)
    }

    override fun hashCode(): Int {
        var result = peerId.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (handshakePayload?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Injectable BLE GATT link abstraction implemented by [PlatformBleLink] and testable fakes.
 */
interface BleLinkAdapter {
    val isSupported: Boolean
    val incomingGattPackets: Flow<BlePacket>
    val connectedPeerCount: StateFlow<Int>

    suspend fun startAdvertising(
        serviceUuid: String = SYNC_BLE_SERVICE_UUID,
        handshakePayload: ByteArray,
    ): Result<Unit>

    suspend fun stopAdvertising()

    fun scanPeers(serviceUuid: String = SYNC_BLE_SERVICE_UUID): Flow<BleDiscoveredPeer>

    suspend fun connectAsCentral(serviceUuid: String = SYNC_BLE_SERVICE_UUID): Result<ByteArray?>

    suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String? = null)

    suspend fun close()
}

expect class PlatformBleLink() : BleLinkAdapter {
    override val isSupported: Boolean
    override val incomingGattPackets: Flow<BlePacket>
    override val connectedPeerCount: StateFlow<Int>

    override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit>
    override suspend fun stopAdvertising()
    override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer>
    override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?>
    override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?)
    override suspend fun close()
}
