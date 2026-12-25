package com.yawave.app.sync

import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.discovery.BleDiscoveredPeer
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.BlePacket
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.BlePacketFramer
import com.yawave.app.sync.transport.BleRole
import com.yawave.app.sync.transport.BleRoomTransport
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class BleRoomTransportTest {

    private class FixedClock(var now: Long) : SyncClock {
        override fun nowMs(): Long = now
        override fun nowNanos(): Long = now * 1_000_000L
    }

    /**
     * In-memory BLE GATT bus that fragments every sent packet into 20-byte MTU chunks
     * via [BlePacketFramer] and reassembles them on the receiving side.
     */
    private class InMemoryBleBus(
        private val handshakePayload: ByteArray = "yawave-sync://v1?room=r1&platform=Android&mode=BLE_ONLY&token=tok".encodeToByteArray(),
        private val mtuChunkSize: Int = 20,
    ) {
        private val hostFramer = BlePacketFramer()
        private val guestFramer = BlePacketFramer()

        private val hostIncoming = MutableSharedFlow<BlePacket>(extraBufferCapacity = 64)
        private val guestIncoming = MutableSharedFlow<BlePacket>(extraBufferCapacity = 64)
        private val hostPeers = MutableStateFlow(0)
        private val hostPeerIds = MutableStateFlow<Set<String>>(emptySet())
        private val guestPeers = MutableStateFlow(0)
        private val guestPeerIds = MutableStateFlow<Set<String>>(emptySet())

        var advertising = false
            private set
        var startAdvertisingCalls = 0
            private set
        var stopAdvertisingCalls = 0
            private set

        val hostLink: BleLinkAdapter = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = hostIncoming.asSharedFlow()
            override val connectedPeerCount: StateFlow<Int> = hostPeers.asStateFlow()
            override val connectedPeerIds: StateFlow<Set<String>> = hostPeerIds.asStateFlow()

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> {
                startAdvertisingCalls++
                advertising = true
                return Result.success(Unit)
            }

            override suspend fun stopAdvertising() {
                stopAdvertisingCalls++
                advertising = false
            }

            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()

            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("Host does not connect as central"))

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
                val chunks = guestFramer.encodeAndChunk(bytes, maxChunkSize = mtuChunkSize)
                for (chunk in chunks) {
                    guestFramer.feed(HOST_PEER_ID, chunk).forEach { payload ->
                        guestIncoming.emit(BlePacket(senderPeerId = HOST_PEER_ID, bytes = payload))
                    }
                }
            }

            override suspend fun close() {
                advertising = false
                hostPeers.value = 0
                hostPeerIds.value = emptySet()
                hostFramer.clear()
            }
        }

        val guestLink: BleLinkAdapter = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = guestIncoming.asSharedFlow()
            override val connectedPeerCount: StateFlow<Int> = guestPeers.asStateFlow()
            override val connectedPeerIds: StateFlow<Set<String>> = guestPeerIds.asStateFlow()

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.failure(UnsupportedOperationException("Guest does not advertise"))

            override suspend fun stopAdvertising() = Unit

            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()

            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> {
                guestPeers.value = 1
                guestPeerIds.value = setOf(HOST_PEER_ID)
                hostPeers.value = 1
                hostPeerIds.value = setOf(GUEST_PEER_ID)
                return Result.success(handshakePayload)
            }

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
                val chunks = hostFramer.encodeAndChunk(bytes, maxChunkSize = mtuChunkSize)
                for (chunk in chunks) {
                    hostFramer.feed(GUEST_PEER_ID, chunk).forEach { payload ->
                        hostIncoming.emit(BlePacket(senderPeerId = GUEST_PEER_ID, bytes = payload))
                    }
                }
            }

            override suspend fun close() {
                guestPeers.value = 0
                guestPeerIds.value = emptySet()
                hostPeers.value = 0
                hostPeerIds.value = emptySet()
                guestFramer.clear()
            }
        }

        companion object {
            const val HOST_PEER_ID = "host"
            const val GUEST_PEER_ID = "guest-ble-1"
        }
    }

    @Test
    fun framerChunksAndReassemblesAcrossMultiple20ByteChunksAndPeers() {
        val framer = BlePacketFramer()
        val payloadA1 = ByteArray(75) { i -> (i + 1).toByte() }
        val payloadA2 = "second-frame-for-peer-a".encodeToByteArray()
        val payloadB1 = ByteArray(63) { i -> (200 - i).toByte() }

        val chunksA = framer.encodeAndChunk(payloadA1, maxChunkSize = 20) +
            framer.encodeAndChunk(payloadA2, maxChunkSize = 20)
        val chunksB = framer.encodeAndChunk(payloadB1, maxChunkSize = 20)

        assertTrue(chunksA.all { it.size <= 20 })
        assertTrue(chunksB.all { it.size <= 20 })

        val outA = mutableListOf<ByteArray>()
        val outB = mutableListOf<ByteArray>()

        val maxRounds = maxOf(chunksA.size, chunksB.size)
        for (i in 0 until maxRounds) {
            if (i < chunksA.size) {
                outA += framer.feed("peer-a", chunksA[i])
            }
            if (i < chunksB.size) {
                outB += framer.feed("peer-b", chunksB[i])
            }
        }

        assertEquals(2, outA.size)
        assertContentEquals(payloadA1, outA[0])
        assertContentEquals(payloadA2, outA[1])

        assertEquals(1, outB.size)
        assertContentEquals(payloadB1, outB[0])
    }

    @Test
    fun framerHandlesCoalescedFramesAndRejectsOversizedFramesSafely() {
        val framer = BlePacketFramer(maxFrameBytes = 128)
        assertFailsWith<IllegalArgumentException> {
            framer.encodeFrame(ByteArray(129))
        }

        // Oversized header (0xFFFF = 65535 > 128) should clear buffer without emitting or growing.
        val malformedHeader = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x01, 0x02, 0x03)
        assertTrue(framer.feed("bad-peer", malformedHeader).isEmpty())

        // Coalesced valid frames after reset must still decode cleanly.
        val valid1 = "alpha".encodeToByteArray()
        val valid2 = "beta-frame".encodeToByteArray()
        val coalesced = framer.encodeFrame(valid1) + framer.encodeFrame(valid2)
        val decoded = framer.feed("bad-peer", coalesced)
        assertEquals(2, decoded.size)
        assertContentEquals(valid1, decoded[0])
        assertContentEquals(valid2, decoded[1])
    }

    @Test
    fun bleRoomTransportRoundTripsPingPongAndLoadTrackReady() = runTest {
        val bus = InMemoryBleBus(mtuChunkSize = 20)
        val hostClock = FixedClock(5_000L)
        val guestClock = FixedClock(1_000L)

        val hostTransport = BleRoomTransport(
            role = BleRole.HOST,
            handshakePayload = "yawave-sync://v1?room=r1&platform=Android&mode=BLE_ONLY&token=tok".encodeToByteArray(),
            bleLink = bus.hostLink,
            clock = hostClock,
            parentScope = backgroundScope,
        )
        val guestTransport = BleRoomTransport(
            role = BleRole.GUEST,
            bleLink = bus.guestLink,
            clock = guestClock,
            parentScope = backgroundScope,
        )

        val hostReceived = mutableListOf<IncomingSyncEnvelope>()
        val guestReceived = mutableListOf<IncomingSyncEnvelope>()
        val hostCollectJob = backgroundScope.launch {
            hostTransport.incoming.collect { hostReceived += it }
        }
        val guestCollectJob = backgroundScope.launch {
            guestTransport.incoming.collect { guestReceived += it }
        }

        hostTransport.start()
        assertTrue(bus.advertising)
        val hostInitialState = assertIs<TransportConnectionState.Connected>(hostTransport.connectionState.value)
        assertEquals(TransportKind.LOCAL_BLE, hostInitialState.transportKind)
        assertEquals(0, hostInitialState.peerCount)

        guestTransport.start()
        runCurrent()
        val guestState = assertIs<TransportConnectionState.Connected>(guestTransport.connectionState.value)
        assertEquals(TransportKind.LOCAL_BLE, guestState.transportKind)
        assertEquals(1, guestState.peerCount)

        val hostConnectedState = assertIs<TransportConnectionState.Connected>(hostTransport.connectionState.value)
        assertEquals(1, hostConnectedState.peerCount)
        assertEquals(setOf(InMemoryBleBus.GUEST_PEER_ID), hostConnectedState.connectedPeerIds)

        // 1) Guest -> Host PING, Host -> Guest PONG
        val ping = SyncMessage.Ping(seq = 1L, clientSendMonoMs = 1_000L)
        guestTransport.send(ping)
        runCurrent()

        assertEquals(1, hostReceived.size)
        assertEquals(InMemoryBleBus.GUEST_PEER_ID, hostReceived[0].senderPeerId)
        assertEquals(5_000L, hostReceived[0].receivedLocalMonoMs)
        assertEquals(ping, hostReceived[0].message)

        val pong = SyncMessage.Pong(
            seq = 2L,
            clientSendMonoMs = 1_000L,
            hostRecvMonoMs = 5_000L,
            hostSendMonoMs = 5_005L,
        )
        hostTransport.send(pong, targetPeerId = InMemoryBleBus.GUEST_PEER_ID)
        runCurrent()

        assertEquals(1, guestReceived.size)
        assertEquals(InMemoryBleBus.HOST_PEER_ID, guestReceived[0].senderPeerId)
        assertEquals(1_000L, guestReceived[0].receivedLocalMonoMs)
        assertEquals(pong, guestReceived[0].message)

        // 2) Host -> Guest LOAD_TRACK, Guest -> Host READY
        val loadTrack = SyncMessage.LoadTrack(
            seq = 3L,
            commandId = "cmd-load-1",
            trackId = "track-99",
            title = "Midnight Echo",
            artists = "YaWave Duo",
            durationMs = 180_000L,
            fileSizeBytes = 6_500_000L,
            audioExtension = "mp3",
            contentSha256Prefix = "deadbeef",
            transferPath = null,
            startPositionMs = 0L,
        )
        hostTransport.send(loadTrack)
        runCurrent()

        assertEquals(2, guestReceived.size)
        assertEquals(loadTrack, guestReceived[1].message)

        val ready = SyncMessage.Ready(
            seq = 4L,
            commandId = "cmd-load-1",
            peerId = InMemoryBleBus.GUEST_PEER_ID,
            trackId = "track-99",
            source = TrackReadySource.LOCAL_CACHE,
            bufferedPositionMs = 0L,
        )
        guestTransport.send(ready)
        runCurrent()

        assertEquals(2, hostReceived.size)
        assertEquals(ready, hostReceived[1].message)

        hostCollectJob.cancel()
        guestCollectJob.cancel()
        guestTransport.stop()
        hostTransport.stop()
        assertIs<TransportConnectionState.Disconnected>(guestTransport.connectionState.value)
        assertIs<TransportConnectionState.Disconnected>(hostTransport.connectionState.value)
    }

    @Test
    fun hostTransportWithAlreadyAdvertisingSkipsStartAdvertisingAndPreservesGattAndStop() = runTest {
        val bus = InMemoryBleBus(mtuChunkSize = 20)
        val clock = FixedClock(1_000L)

        // Simulate SyncDiscoveryCoordinator having already started advertising with beacon
        bus.hostLink.startAdvertisingWithBeacon(
            handshakePayload = "invite".encodeToByteArray(),
            beacon = null,
            roomPreviewJson = null,
        )
        assertEquals(1, bus.startAdvertisingCalls)

        val hostTransport = BleRoomTransport(
            role = BleRole.HOST,
            handshakePayload = "invite".encodeToByteArray(),
            bleLink = bus.hostLink,
            clock = clock,
            parentScope = backgroundScope,
            alreadyAdvertising = true,
        )
        val guestTransport = BleRoomTransport(
            role = BleRole.GUEST,
            bleLink = bus.guestLink,
            clock = clock,
            parentScope = backgroundScope,
        )

        val hostReceived = mutableListOf<IncomingSyncEnvelope>()
        val collectJob = backgroundScope.launch {
            hostTransport.incoming.collect { hostReceived += it }
        }

        hostTransport.start()
        assertEquals(1, bus.startAdvertisingCalls)
        assertTrue(bus.advertising)

        guestTransport.start()
        runCurrent()

        val ping = SyncMessage.Ping(seq = 1L, clientSendMonoMs = 1_000L)
        guestTransport.send(ping)
        runCurrent()
        assertEquals(1, hostReceived.size)
        assertEquals(ping, hostReceived[0].message)

        collectJob.cancel()
        guestTransport.stop()
        hostTransport.stop()
        assertEquals(1, bus.stopAdvertisingCalls)
    }

    @Test
    fun bleRoomTransportPropagatesConnectedPeerIdsOnMultiPeerConnectAndDisconnect() = runTest {
        val packets = MutableSharedFlow<BlePacket>(extraBufferCapacity = 16)
        val peerCount = MutableStateFlow(0)
        val peerIds = MutableStateFlow<Set<String>>(emptySet())
        val fakeHostLink = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = packets.asSharedFlow()
            override val connectedPeerCount: StateFlow<Int> = peerCount.asStateFlow()
            override val connectedPeerIds: StateFlow<Set<String>> = peerIds.asStateFlow()

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.success(Unit)
            override suspend fun stopAdvertising() {}
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException())
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {}
            override suspend fun close() {
                peerCount.value = 0
                peerIds.value = emptySet()
            }
        }

        val transport = BleRoomTransport(
            role = BleRole.HOST,
            bleLink = fakeHostLink,
            clock = FixedClock(1_000L),
            parentScope = backgroundScope,
        )
        transport.start()
        runCurrent()

        peerIds.value = setOf("ble-p1", "ble-p2")
        peerCount.value = 2
        runCurrent()
        val bothConnected = assertIs<TransportConnectionState.Connected>(transport.connectionState.value)
        assertEquals(2, bothConnected.peerCount)
        assertEquals(setOf("ble-p1", "ble-p2"), bothConnected.connectedPeerIds)

        peerIds.value = setOf("ble-p1")
        peerCount.value = 1
        runCurrent()
        val afterDisconnect = assertIs<TransportConnectionState.Connected>(transport.connectionState.value)
        assertEquals(1, afterDisconnect.peerCount)
        assertEquals(setOf("ble-p1"), afterDisconnect.connectedPeerIds)

        transport.stop()
    }

    @Test
    fun bleHostRejectsUnauthenticatedFramesUntilValidTokenPing() = runTest {
        val secretToken = "ble-secret-token-1234"
        val handshake = "yawave-sync://v1?room=r-auth&platform=Android&mode=BLE_ONLY&token=$secretToken".encodeToByteArray()
        val bus = InMemoryBleBus(handshakePayload = handshake, mtuChunkSize = 32)
        val clock = FixedClock(5_000L)

        val hostTransport = BleRoomTransport(
            role = BleRole.HOST,
            handshakePayload = handshake,
            bleLink = bus.hostLink,
            clock = clock,
            parentScope = backgroundScope,
            sessionToken = secretToken,
        )
        // Guest without explicit sessionToken relies on encrypted handshake payload.
        val guestTransport = BleRoomTransport(
            role = BleRole.GUEST,
            bleLink = bus.guestLink,
            clock = clock,
            parentScope = backgroundScope,
        )

        val hostReceived = mutableListOf<IncomingSyncEnvelope>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            hostTransport.incoming.collect { hostReceived += it }
        }

        hostTransport.start()
        guestTransport.start()
        runCurrent()

        // 1) Non-Ping frame from unauthenticated peer must be dropped
        val unauthReady = SyncMessage.Ready(
            seq = 1L,
            commandId = "cmd-unauth",
            peerId = "attacker",
            trackId = "t1",
            source = TrackReadySource.LOCAL_CACHE,
            bufferedPositionMs = 0L,
        )
        bus.guestLink.sendGattPacket(SyncProtocolCodec.encode(unauthReady).encodeToByteArray())
        runCurrent()
        assertEquals(0, hostReceived.size)

        // 2) Ping with wrong token must be dropped and NOT authenticate the peer
        val badPing = SyncMessage.Ping(seq = 2L, clientSendMonoMs = 5_000L, sessionToken = "wrong-token")
        bus.guestLink.sendGattPacket(SyncProtocolCodec.encode(badPing).encodeToByteArray())
        runCurrent()
        assertEquals(0, hostReceived.size)

        // 3) Guest send(Ping) auto-attaches token extracted from encrypted handshake payload -> authenticates peer
        guestTransport.send(SyncMessage.Ping(seq = 3L, clientSendMonoMs = 5_100L))
        runCurrent()
        assertEquals(1, hostReceived.size)
        assertIs<SyncMessage.Ping>(hostReceived[0].message)

        // 4) Subsequent non-Ping frame from authenticated peer is delivered
        guestTransport.send(unauthReady)
        runCurrent()
        assertEquals(2, hostReceived.size)
        assertEquals(unauthReady, hostReceived[1].message)

        collectJob.cancel()
        guestTransport.stop()
        hostTransport.stop()
    }
}
