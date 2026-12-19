package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.discovery.BleBeaconFlags
import com.yawave.app.sync.discovery.BleDiscoveredPeer
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.BlePacket
import com.yawave.app.sync.discovery.BleProximityBeacon
import com.yawave.app.sync.discovery.BleProximityConfig
import com.yawave.app.sync.discovery.BleProximityScanner
import com.yawave.app.sync.discovery.BleRoomPreviewInfo
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.ui.SyncRoomController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class BleProximityScannerTest {

    private class FakeSyncClock(var nowMs: Long = 1_000L) : SyncClock {
        override fun nowMs(): Long = nowMs
        override fun nowNanos(): Long = nowMs * 1_000_000L
    }

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {}
        override fun play() {}
        override fun pause() {}
        override fun stop() {}
        override fun seekTo(positionSec: Float) {}
        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}
    }

    private class FakeScanBleLink(
        override val isSupported: Boolean = true,
    ) : BleLinkAdapter {
        private val packets = MutableSharedFlow<BlePacket>(extraBufferCapacity = 16)
        private val peersCount = MutableStateFlow(0)
        val scanResults = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 64)
        var previewPayloadByPeer: MutableMap<String, ByteArray?> = mutableMapOf()
        var previewReadCalls: Int = 0
        var activeScanCollectors: Int = 0

        override val incomingGattPackets: Flow<BlePacket> = packets.asSharedFlow()
        override val connectedPeerCount: StateFlow<Int> = peersCount.asStateFlow()

        override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
            Result.success(Unit)

        override suspend fun stopAdvertising() {}

        override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = kotlinx.coroutines.flow.flow {
            activeScanCollectors++
            try {
                scanResults.collect { emit(it) }
            } finally {
                activeScanCollectors--
            }
        }

        override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray? {
            previewReadCalls++
            return previewPayloadByPeer[peerId]
        }

        override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
            Result.success(null)

        override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {}

        override suspend fun close() {}
    }

    @Test
    fun beaconBinaryAndCompactLocalNameRoundTripAndCorruptedChecksumRejection() {
        val original = BleProximityBeacon(
            protocolVersion = 1,
            roomCode = "AB12",
            flags = BleBeaconFlags.HOST_ANDROID or BleBeaconFlags.NEEDS_WIFI or BleBeaconFlags.IS_PLAYING,
            txPowerLevel = -59,
        )
        val encoded = original.encodeToBytes()
        assertEquals(12, encoded.size)
        assertEquals('Y'.code.toByte(), encoded[9])
        assertEquals('W'.code.toByte(), encoded[10])

        val decoded = BleProximityBeacon.decodeFromBytes(encoded)
        assertEquals(original, decoded)

        val corruptedChecksum = encoded.copyOf().also { it[11] = (it[11].toInt() xor 0x01).toByte() }
        assertNull(BleProximityBeacon.decodeFromBytes(corruptedChecksum))

        val corruptedMagic = encoded.copyOf().also { it[9] = 'X'.code.toByte() }
        assertNull(BleProximityBeacon.decodeFromBytes(corruptedMagic))
        assertNull(BleProximityBeacon.decodeFromBytes(encoded.copyOf(11)))

        val iosBeacon = BleProximityBeacon(
            protocolVersion = 1,
            roomCode = "9Z8Y7X",
            flags = BleBeaconFlags.HOST_IOS or BleBeaconFlags.NEEDS_WIFI,
        )
        val localName = iosBeacon.encodeCompactLocalName()
        assertEquals("YW1:9Z8Y7X:6", localName)
        assertEquals(iosBeacon, BleProximityBeacon.decodeCompactLocalName(localName))
        assertNull(BleProximityBeacon.decodeCompactLocalName("OtherDevice"))
        assertNull(BleProximityBeacon.decodeCompactLocalName("YW1::6"))
        assertNull(BleProximityBeacon.decodeCompactLocalName("YW1:ABC:zz"))
    }

    @Test
    fun weakRssiNeverTriggersAndStrongRssiTriggersAfterMinSamplesAndHoldDuration() = runTest {
        val clock = FakeSyncClock(nowMs = 10_000L)
        val bleLink = FakeScanBleLink()
        val beacon = BleProximityBeacon(
            roomCode = "R101",
            flags = BleBeaconFlags.HOST_ANDROID or BleBeaconFlags.NEEDS_WIFI,
        )
        val previewJson = Json.encodeToString(
            BleRoomPreviewInfo.serializer(),
            BleRoomPreviewInfo(
                roomCode = "R101",
                hostName = "Алексей",
                currentTrackTitle = "Midnight City",
                currentTrackArtist = "M83",
                inviteUri = "yawave-sync://v1?room=room-R101&platform=android&mode=LAN_BONJOUR&host=192.168.1.10&port=8080&token=t1",
                needsWifi = true,
            ),
        ).encodeToByteArray()
        bleLink.previewPayloadByPeer["AA:BB:CC:DD:EE:01"] = previewJson

        val scanner = BleProximityScanner(bleLink = bleLink, clock = clock)
        scanner.start(backgroundScope)
        runCurrent()

        // Weak RSSI (-75 dBm) across multiple samples & >500ms never triggers
        repeat(5) { idx ->
            clock.nowMs = 10_000L + idx * 300L
            bleLink.scanResults.emit(
                BleDiscoveredPeer(
                    peerId = "AA:BB:CC:DD:EE:01",
                    name = null,
                    handshakePayload = null,
                    rssiDbm = -75,
                    serviceData = beacon.encodeToBytes(),
                ),
            )
            runCurrent()
        }
        assertNull(scanner.candidate.value)
        assertEquals(0, bleLink.previewReadCalls)

        // Fresh peer with strong RSSI (-52 dBm) checks minSamples=3 and holdDurationMs=500ms
        val peer2 = "AA:BB:CC:DD:EE:02"
        val beacon2 = BleProximityBeacon(
            roomCode = "R202",
            flags = BleBeaconFlags.HOST_IOS,
        )
        bleLink.previewPayloadByPeer[peer2] = Json.encodeToString(
            BleRoomPreviewInfo.serializer(),
            BleRoomPreviewInfo(
                roomCode = "R202",
                hostName = "Мария",
                currentTrackTitle = "Nightcall",
                currentTrackArtist = "Kavinsky",
                inviteUri = "yawave-sync://v1?room=room-R202&platform=ios&mode=BLE_ONLY&token=t2",
                needsWifi = false,
            ),
        ).encodeToByteArray()

        clock.nowMs = 20_000L
        bleLink.scanResults.emit(
            BleDiscoveredPeer(peerId = peer2, name = beacon2.encodeCompactLocalName(), handshakePayload = null, rssiDbm = -52),
        )
        runCurrent()
        assertNull(scanner.candidate.value) // sample 1

        clock.nowMs = 20_250L
        bleLink.scanResults.emit(
            BleDiscoveredPeer(peerId = peer2, name = beacon2.encodeCompactLocalName(), handshakePayload = null, rssiDbm = -52),
        )
        runCurrent()
        assertNull(scanner.candidate.value) // sample 2, only 250ms elapsed

        clock.nowMs = 20_400L
        bleLink.scanResults.emit(
            BleDiscoveredPeer(peerId = peer2, name = beacon2.encodeCompactLocalName(), handshakePayload = null, rssiDbm = -52),
        )
        runCurrent()
        assertNull(scanner.candidate.value) // sample 3, but hold duration 400ms < 500ms

        clock.nowMs = 20_550L
        bleLink.scanResults.emit(
            BleDiscoveredPeer(peerId = peer2, name = beacon2.encodeCompactLocalName(), handshakePayload = null, rssiDbm = -52),
        )
        runCurrent()

        val candidate = scanner.candidate.value
        assertNotNull(candidate)
        assertEquals(peer2, candidate.peerId)
        assertEquals("R202", candidate.roomCode)
        assertEquals("Мария", candidate.hostName)
        assertEquals("Nightcall", candidate.currentTrackTitle)
        assertEquals("Kavinsky", candidate.currentTrackArtist)
        assertFalse(candidate.needsWifi)
        assertEquals(-52, candidate.rssiDbm)
        assertEquals(1, bleLink.previewReadCalls)

        scanner.stop()
    }

    @Test
    fun dismissSuppressesDuringCooldownAndResetsAfterExpiryOrFarRssi() = runTest {
        val clock = FakeSyncClock(nowMs = 1_000L)
        val bleLink = FakeScanBleLink()
        val peerId = "peer-spam"
        val beacon = BleProximityBeacon(roomCode = "SPAM1", flags = BleBeaconFlags.HOST_ANDROID)
        val scanner = BleProximityScanner(
            bleLink = bleLink,
            clock = clock,
            config = BleProximityConfig(
                rssiTriggerThresholdDbm = -58,
                rssiResetThresholdDbm = -85,
                holdDurationMs = 500L,
                dismissCooldownMs = 180_000L,
                minSamples = 3,
            ),
        )
        scanner.start(backgroundScope)
        runCurrent()

        suspend fun emitCloseBurst(startMs: Long) {
            val times = listOf(startMs, startMs + 250L, startMs + 550L)
            for (t in times) {
                clock.nowMs = t
                bleLink.scanResults.emit(
                    BleDiscoveredPeer(
                        peerId = peerId,
                        name = null,
                        handshakePayload = null,
                        rssiDbm = -50,
                        serviceData = beacon.encodeToBytes(),
                    ),
                )
                runCurrent()
            }
        }

        // Initial trigger
        emitCloseBurst(startMs = 1_000L)
        assertNotNull(scanner.candidate.value)

        // Dismiss at t = 2_000ms
        clock.nowMs = 2_000L
        scanner.dismissCurrent()
        assertNull(scanner.candidate.value)

        // Within 3-minute cooldown (t = 60_000ms), strong RSSI must remain suppressed
        emitCloseBurst(startMs = 60_000L)
        assertNull(scanner.candidate.value)

        // Moving phone far away (RSSI <= -85 dBm) resets cooldown immediately
        clock.nowMs = 65_000L
        bleLink.scanResults.emit(
            BleDiscoveredPeer(
                peerId = peerId,
                name = null,
                handshakePayload = null,
                rssiDbm = -88,
                serviceData = beacon.encodeToBytes(),
            ),
        )
        runCurrent()
        assertNull(scanner.candidate.value)

        // Bringing phone close again re-triggers once EMA climbs above -58 and holds >= 500ms
        for (t in listOf(66_000L, 66_100L, 66_200L, 66_300L, 66_600L, 66_850L)) {
            clock.nowMs = t
            bleLink.scanResults.emit(
                BleDiscoveredPeer(
                    peerId = peerId,
                    name = null,
                    handshakePayload = null,
                    rssiDbm = -50,
                    serviceData = beacon.encodeToBytes(),
                ),
            )
            runCurrent()
        }
        assertNotNull(scanner.candidate.value)

        // Dismiss again at t = 70_000ms
        clock.nowMs = 70_000L
        scanner.dismissCurrent()
        assertNull(scanner.candidate.value)

        // Still suppressed at 249_999ms (179_999ms elapsed)
        emitCloseBurst(startMs = 249_000L)
        assertNull(scanner.candidate.value)

        // After full 3-minute cooldown (70_000 + 180_000 = 250_000ms), re-triggers cleanly
        emitCloseBurst(startMs = 250_500L)
        assertNotNull(scanner.candidate.value)

        scanner.stop()
    }

    @Test
    fun controllerManagesForegroundScannerLifecycleAndAcceptsCandidate() = runTest {
        val clock = FakeSyncClock(nowMs = 5_000L)
        val bleLink = FakeScanBleLink(isSupported = true)
        val peerId = "peer-ctrl"
        val invite = SyncInvitePayload(
            roomId = "room-ctrl",
            hostPlatform = "android",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = "tok-ctrl",
        )
        val beacon = BleProximityBeacon(roomCode = "ctrl", flags = BleBeaconFlags.HOST_ANDROID)
        bleLink.previewPayloadByPeer[peerId] = Json.encodeToString(
            BleRoomPreviewInfo.serializer(),
            BleRoomPreviewInfo(
                roomCode = "ctrl",
                hostName = "Иван",
                inviteUri = invite.toUri(),
                needsWifi = false,
            ),
        ).encodeToByteArray()

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = bleLink,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )

        controller.setAppForeground(true)
        runCurrent()
        assertEquals(1, bleLink.activeScanCollectors)

        for (t in listOf(5_000L, 5_250L, 5_550L)) {
            clock.nowMs = t
            bleLink.scanResults.emit(
                BleDiscoveredPeer(
                    peerId = peerId,
                    name = null,
                    handshakePayload = null,
                    rssiDbm = -50,
                    serviceData = beacon.encodeToBytes(),
                ),
            )
            runCurrent()
        }
        assertNotNull(controller.proximityCandidate.value)

        controller.acceptProximityCandidate()
        runCurrent()
        assertNull(controller.proximityCandidate.value)
        assertEquals(0, bleLink.activeScanCollectors)
        assertTrue(controller.state.value.isActive)

        controller.setAppForeground(false)
        runCurrent()
        assertEquals(0, bleLink.activeScanCollectors)

        controller.release()
    }
}
