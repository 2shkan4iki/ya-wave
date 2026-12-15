package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.fileUriToLocalPath
import com.yawave.app.network.model.pic
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.discovery.BleDiscoveredPeer
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.BlePacket
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.ui.SyncRoomController
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SyncRoomControllerTest {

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

    private class UnsupportedBleLink : BleLinkAdapter {
        override val isSupported: Boolean = false
        private val packets = MutableSharedFlow<BlePacket>()
        private val peers = MutableStateFlow(0)
        override val incomingGattPackets: Flow<BlePacket> = packets.asSharedFlow()
        override val connectedPeerCount: StateFlow<Int> = peers.asStateFlow()
        override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
            Result.failure(UnsupportedOperationException("BLE unsupported"))
        override suspend fun stopAdvertising() {}
        override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
        override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
            Result.failure(UnsupportedOperationException("BLE unsupported"))
        override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {}
        override suspend fun close() {}
    }

    private val fixedClock = object : SyncClock {
        override fun nowMs(): Long = 10_000L
        override fun nowNanos(): Long = 10_000_000_000L
    }

    @Test
    fun bluetoothOffsetIsClampedToMinus300ToPlus300Ms() = runTest {
        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
        )

        controller.setBluetoothLatencyOffsetMs(450L)
        assertEquals(300L, controller.state.value.bluetoothLatencyOffsetMs)

        controller.setBluetoothLatencyOffsetMs(-999L)
        assertEquals(-300L, controller.state.value.bluetoothLatencyOffsetMs)

        controller.setBluetoothLatencyOffsetMs(125L)
        assertEquals(125L, controller.state.value.bluetoothLatencyOffsetMs)
        controller.release()
    }

    @Test
    fun joinByInviteUriValidatesAndSetsManualWifiFallbackWhenSupported() = runTest {
        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
        )

        controller.joinByInviteUri("not-a-valid-uri")
        assertNotNull(controller.state.value.errorMessage)
        controller.clearError()
        assertNull(controller.state.value.errorMessage)

        controller.joinByManualEndpoint("", 8080, "tok")
        assertNotNull(controller.state.value.errorMessage)
        controller.clearError()

        if (!PlatformHotspotController().canJoinHotspotProgrammatically) {
            val invite = SyncInvitePayload(
                roomId = "room-test",
                hostPlatform = "android",
                transportMode = InviteTransportMode.LOCAL_HOTSPOT,
                wifiSsid = "YaWaveHotspot",
                wifiPassphrase = "secret-password",
                hostIp = "192.168.43.1",
                port = 8080,
                sessionToken = "tok-123",
            )
            controller.joinByInviteUri(invite.toUri())
            runCurrent()

            val pending = controller.state.value.pendingManualWifi
            assertNotNull(pending)
            assertEquals("YaWaveHotspot", pending.ssid)
            assertEquals("secret-password", pending.passphrase)
            assertFalse(controller.state.value.isActive)
            assertEquals(HotspotFallbackReason.PlatformUnsupported, pending.reason)
        }
        controller.release()
    }

    @Test
    fun appStoreNavigatesToSyncRoomAndKeepsIdlePlaybackClean() = runTest {
        val client = HttpClient(MockEngine { respondOk("{}") })
        val store = AppStore(api = YaMusicApi(client = client), scope = backgroundScope)

        store.navigate(AppRoute.SyncRoom)
        assertEquals(AppRoute.SyncRoom, store.state.value.route)
        assertFalse(store.syncRoomController.state.value.isActive)

        store.back()
        assertEquals(AppRoute.Wave, store.state.value.route)
        store.release()
    }

    @Test
    fun fileUriToLocalPathHandlesUnixWindowsAndPercentEncodedPaths() {
        assertEquals(
            "/Users/Test User/covers/track 1.img",
            fileUriToLocalPath("file:///Users/Test%20User/covers/track%201.img"),
        )
        assertEquals(
            "C:/Users/Test User/track.img",
            fileUriToLocalPath("file:///C:/Users/Test%20User/track.img"),
        )
        assertEquals(
            "/data/user/0/com.yawave/files/cover.img",
            fileUriToLocalPath("file:/data/user/0/com.yawave/files/cover.img"),
        )
        assertNull(fileUriToLocalPath("https://example.com/cover.jpg"))
        assertNull(fileUriToLocalPath("   "))
    }

    @Test
    fun picPreservesDirectHttpCoverUrlsWithoutTemplatePlaceholder() {
        val localCoverUrl = "http://192.168.1.10:51234/covers/42?token=abc"
        assertEquals(localCoverUrl, pic(localCoverUrl, 200))
    }
}
