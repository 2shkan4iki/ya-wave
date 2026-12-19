package com.yawave.app.sync.discovery

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

actual class PlatformBleLink actual constructor() : BleLinkAdapter {
    actual override val isSupported: Boolean = false

    private val _incomingGattPackets = MutableSharedFlow<BlePacket>(extraBufferCapacity = 16)
    actual override val incomingGattPackets: Flow<BlePacket> = _incomingGattPackets.asSharedFlow()

    private val _connectedPeerCount = MutableStateFlow(0)
    actual override val connectedPeerCount: StateFlow<Int> = _connectedPeerCount.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    actual override val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    actual override suspend fun startAdvertising(
        serviceUuid: String,
        handshakePayload: ByteArray,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("BLE is not supported on Desktop"))

    actual override suspend fun startAdvertisingWithBeacon(
        serviceUuid: String,
        handshakePayload: ByteArray,
        beacon: BleProximityBeacon?,
        roomPreviewJson: ByteArray?,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("BLE is not supported on Desktop"))

    actual override fun updateRoomPreviewPayload(roomPreviewJson: ByteArray) = Unit

    actual override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray? = null

    actual override suspend fun stopAdvertising() = Unit

    actual override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()

    actual override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
        Result.failure(UnsupportedOperationException("BLE is not supported on Desktop"))

    actual override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit

    actual override suspend fun close() = Unit
}
