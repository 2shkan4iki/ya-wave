package com.yawave.app.sync.discovery

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val EMPTY_BLE_PEER_IDS: StateFlow<Set<String>> = MutableStateFlow<Set<String>>(emptySet()).asStateFlow()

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
    val rssiDbm: Int? = null,
    val serviceData: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BleDiscoveredPeer) return false
        if (peerId != other.peerId) return false
        if (name != other.name) return false
        if (rssiDbm != other.rssiDbm) return false
        val a = handshakePayload
        val b = other.handshakePayload
        if (a != null || b != null) {
            if (a == null || b == null || !a.contentEquals(b)) return false
        }
        val sdA = serviceData
        val sdB = other.serviceData
        if (sdA == null && sdB == null) return true
        if (sdA == null || sdB == null) return false
        return sdA.contentEquals(sdB)
    }

    override fun hashCode(): Int {
        var result = peerId.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (handshakePayload?.contentHashCode() ?: 0)
        result = 31 * result + (rssiDbm ?: 0)
        result = 31 * result + (serviceData?.contentHashCode() ?: 0)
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
    val connectedPeerIds: StateFlow<Set<String>>
        get() = EMPTY_BLE_PEER_IDS

    suspend fun startAdvertising(
        serviceUuid: String = SYNC_BLE_SERVICE_UUID,
        handshakePayload: ByteArray,
    ): Result<Unit>

    suspend fun startAdvertisingWithBeacon(
        serviceUuid: String = SYNC_BLE_SERVICE_UUID,
        handshakePayload: ByteArray,
        beacon: BleProximityBeacon?,
        roomPreviewJson: ByteArray? = null,
    ): Result<Unit> = startAdvertising(serviceUuid, handshakePayload)

    fun updateRoomPreviewPayload(roomPreviewJson: ByteArray) {}

    suspend fun readRoomPreviewInfo(
        peerId: String,
        serviceUuid: String = SYNC_BLE_SERVICE_UUID,
    ): ByteArray? = null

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
    override val connectedPeerIds: StateFlow<Set<String>>

    override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit>
    override suspend fun startAdvertisingWithBeacon(
        serviceUuid: String,
        handshakePayload: ByteArray,
        beacon: BleProximityBeacon?,
        roomPreviewJson: ByteArray?,
    ): Result<Unit>
    override fun updateRoomPreviewPayload(roomPreviewJson: ByteArray)
    override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray?
    override suspend fun stopAdvertising()
    override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer>
    override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?>
    override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?)
    override suspend fun close()
}
