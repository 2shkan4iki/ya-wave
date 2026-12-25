package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.fileUriToLocalPath
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.pic
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.discovery.BleDiscoveredPeer
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.BlePacket
import com.yawave.app.sync.discovery.BleProximityBeacon
import com.yawave.app.sync.discovery.BleRoomPreviewInfo
import com.yawave.app.sync.discovery.GuestJoinOutcome
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.discovery.SyncDiscoveryCoordinator
import com.yawave.app.sync.discovery.SyncPermissionStatus
import com.yawave.app.sync.discovery.txtValue
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.guest.SyncTempCache
import com.yawave.app.sync.host.LocalSyncHostServer
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.ui.GuestActionFeedback
import com.yawave.app.sync.ui.GuestRequestSubmitResult
import com.yawave.app.sync.ui.HostApprovedGuestAction
import com.yawave.app.sync.ui.SyncRoomController
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondOk
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class SyncRoomControllerTest {

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
        var loadCalls = 0
        val loadedUrls = mutableListOf<Pair<String, String>>()
        val crossfadeUrls = mutableListOf<Triple<String, String, Boolean>>()
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadCalls++
            loadedUrls += url to userAgent
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 180f,
                buffering = false,
            )
        }
        override fun crossfadeTo(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            durationSec: Float,
            djMode: Boolean,
        ) {
            crossfadeUrls += Triple(url, userAgent, djMode)
            _state.value = AudioPlaybackState(status = PlaybackStatus.Playing, durationSec = 180f)
        }
        override fun crossfadeTo(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            durationSec: Float,
            djMode: Boolean,
            djSettings: DjMixSettings,
            seekToSec: Float,
            outgoingBpm: Float?,
        ) {
            crossfadeUrls += Triple(url, userAgent, djMode)
            _state.value = AudioPlaybackState(status = PlaybackStatus.Playing, positionSec = seekToSec, durationSec = 180f)
        }
        override fun play() {
            _state.value = _state.value.copy(status = PlaybackStatus.Playing)
        }
        override fun pause() {
            _state.value = _state.value.copy(status = PlaybackStatus.Paused)
        }
        override fun stop() {
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }
        override fun seekTo(positionSec: Float) {
            _state.value = _state.value.copy(positionSec = positionSec)
        }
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

    private class SchedulerClock(private val scheduler: TestCoroutineScheduler) : SyncClock {
        override fun nowMs(): Long = scheduler.currentTime
        override fun nowNanos(): Long = scheduler.currentTime * 1_000_000L
    }

    private class InMemoryBlePair {
        private val hostIncoming = MutableSharedFlow<BlePacket>(extraBufferCapacity = 64)
        private val guestIncoming = MutableSharedFlow<BlePacket>(extraBufferCapacity = 64)
        private val hostPeers = MutableStateFlow(0)
        private val guestPeers = MutableStateFlow(0)
        private val scanFlow = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 8)
        private var handshakeBytes: ByteArray? = null

        var activeScanCollectors = 0
            private set
        var guestCloseCalls = 0
            private set

        val hostBle: BleLinkAdapter = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = hostIncoming.asSharedFlow()
            override val connectedPeerCount: StateFlow<Int> = hostPeers.asStateFlow()

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> {
                handshakeBytes = handshakePayload
                return Result.success(Unit)
            }

            override suspend fun startAdvertisingWithBeacon(
                serviceUuid: String,
                handshakePayload: ByteArray,
                beacon: BleProximityBeacon?,
                roomPreviewJson: ByteArray?,
            ): Result<Unit> {
                handshakeBytes = handshakePayload
                return Result.success(Unit)
            }

            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("Host does not connect"))

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
                guestIncoming.emit(BlePacket(senderPeerId = "host", bytes = bytes))
            }

            override suspend fun close() {
                hostPeers.value = 0
            }
        }

        val guestBle: BleLinkAdapter = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = guestIncoming.asSharedFlow()
            override val connectedPeerCount: StateFlow<Int> = guestPeers.asStateFlow()

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.failure(UnsupportedOperationException("Guest does not advertise"))

            override suspend fun stopAdvertising() = Unit

            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = kotlinx.coroutines.flow.flow {
                activeScanCollectors++
                try {
                    scanFlow.collect { emit(it) }
                } finally {
                    activeScanCollectors--
                }
            }

            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> {
                guestPeers.value = 1
                hostPeers.value = 1
                return Result.success(handshakeBytes)
            }

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
                hostIncoming.emit(BlePacket(senderPeerId = "guest-1", bytes = bytes))
            }

            override suspend fun close() {
                guestCloseCalls++
                guestPeers.value = 0
                hostPeers.value = 0
            }
        }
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
            initialFeatureEnabled = true,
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

    @Test
    fun setFeatureEnabledGatesProximityScannerAndStopsActiveRoomWhenDisabled() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = false,
        )

        // Disabled by default -> foreground does not start BLE proximity scanner
        controller.setAppForeground(true)
        runCurrent()
        assertEquals(0, blePair.activeScanCollectors)
        assertFalse(controller.state.value.featureEnabled)

        // Enable feature -> scanner starts
        controller.setFeatureEnabled(true)
        runCurrent()
        assertTrue(controller.state.value.featureEnabled)
        assertEquals(1, blePair.activeScanCollectors)

        // Start host room -> scanner stops, room becomes active
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertTrue(hostController.state.value.isActive)

        // Disable feature -> leaves active room & clears state
        hostController.setFeatureEnabled(false)
        runCurrent()
        assertFalse(hostController.state.value.featureEnabled)
        assertFalse(hostController.state.value.isActive)

        controller.setFeatureEnabled(false)
        runCurrent()
        assertEquals(0, blePair.activeScanCollectors)

        hostController.release()
        controller.release()
    }

    @Test
    fun hostApprovalQueueSupportsAskApproveDenyAllowPolicySweepsDedupAndExpiry() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)

        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-u" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            initialGuestPermissions = GuestPlaybackPermissions(
                pausePlay = GuestPermissionMode.ASK,
                seek = GuestPermissionMode.DENY,
                skip = GuestPermissionMode.ALLOW,
                queue = GuestPermissionMode.ASK,
            ),
            requestExpiryMs = 5_000L,
            guestRequestThrottleMs = 600L,
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-u" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            guestDisplayNameProvider = { "Боб" },
            guestRequestThrottleMs = 600L,
        )

        val approvedOnHost = mutableListOf<HostApprovedGuestAction>()
        val feedbackOnGuest = mutableListOf<GuestActionFeedback>()
        val hostJob = backgroundScope.launch { hostController.hostApprovedActions.collect { approvedOnHost += it } }
        val guestJob = backgroundScope.launch { guestController.guestActionFeedback.collect { feedbackOnGuest += it } }

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        val inviteUri = hostController.state.value.inviteUri!!
        guestController.joinByInviteUri(inviteUri)
        runCurrent()

        assertTrue(hostController.state.value.isActive)
        assertTrue(guestController.state.value.isActive)
        assertEquals(SyncRole.GUEST, guestController.state.value.role)
        assertEquals(GuestPermissionMode.ALLOW, guestController.state.value.effectiveGuestPermissions.skip)
        assertEquals(GuestPermissionMode.DENY, guestController.state.value.effectiveGuestPermissions.seek)

        // 1) DENY mode blocks on guest immediately
        val deniedResult = guestController.requestGuestAction(GuestActionKind.SEEK, targetPositionMs = 15_000L)
        assertEquals(GuestRequestSubmitResult.BLOCKED_BY_POLICY, deniedResult)

        // 2) ALLOW mode auto-executes on host without queueing in pendingHostRequests
        val allowResult = guestController.requestGuestAction(GuestActionKind.SKIP_NEXT)
        assertEquals(GuestRequestSubmitResult.SENT_ALLOWED, allowResult)
        runCurrent()
        assertEquals(0, hostController.pendingHostRequests.value.size)
        assertEquals(1, approvedOnHost.size)
        assertEquals(GuestActionKind.SKIP_NEXT, approvedOnHost[0].action)
        assertEquals(GuestActionDecision.APPROVED, feedbackOnGuest.last().decision)

        // 3) ASK mode queues on host, approveGuestAction executes & responds APPROVED
        val askPlayResult = guestController.requestGuestAction(GuestActionKind.PLAY)
        assertEquals(GuestRequestSubmitResult.SENT_FOR_APPROVAL, askPlayResult)
        runCurrent()
        assertEquals(1, hostController.pendingHostRequests.value.size)
        val reqId1 = hostController.pendingHostRequests.value[0].requestId
        assertEquals("Боб", hostController.pendingHostRequests.value[0].requesterName)

        // Throttle check within 600ms
        assertEquals(GuestRequestSubmitResult.THROTTLED, guestController.requestGuestAction(GuestActionKind.PLAY))

        hostController.approveGuestAction(reqId1)
        runCurrent()
        assertEquals(0, hostController.pendingHostRequests.value.size)
        assertEquals(2, approvedOnHost.size)
        assertEquals(GuestActionKind.PLAY, approvedOnHost[1].action)
        assertEquals(GuestActionDecision.APPROVED, feedbackOnGuest.last().decision)

        // 4) ASK -> denyGuestAction replies DENIED_BY_HOST
        advanceTimeBy(700L)
        guestController.requestGuestAction(GuestActionKind.PAUSE)
        runCurrent()
        assertEquals(1, hostController.pendingHostRequests.value.size)
        hostController.denyGuestAction(hostController.pendingHostRequests.value[0].requestId)
        runCurrent()
        assertEquals(0, hostController.pendingHostRequests.value.size)
        assertEquals(GuestActionDecision.DENIED_BY_HOST, feedbackOnGuest.last().decision)

        // 5) Deduplication: two PLAY_TRACK requests replace old with EXPIRED
        val track1 = GuestRequestedTrack(trackId = "t1", title = "Song 1", artists = "Art")
        val track2 = GuestRequestedTrack(trackId = "t2", title = "Song 2", artists = "Art")
        guestController.requestGuestAction(GuestActionKind.PLAY_TRACK, targetTrack = track1)
        runCurrent()
        assertEquals(1, hostController.pendingHostRequests.value.size)
        advanceTimeBy(700L)
        guestController.requestGuestAction(GuestActionKind.PLAY_TRACK, targetTrack = track2)
        runCurrent()
        assertEquals(1, hostController.pendingHostRequests.value.size)
        assertEquals("t2", hostController.pendingHostRequests.value[0].targetTrack?.trackId)
        assertTrue(feedbackOnGuest.any { it.decision == GuestActionDecision.EXPIRED && it.targetTrackTitle == "Song 1" })

        // 6) Mid-queue permission change sweeps queued requests (queue -> ALLOW auto-approves!)
        hostController.setHostGuestPermissions(
            hostController.state.value.effectiveGuestPermissions.copy(queue = GuestPermissionMode.ALLOW),
        )
        runCurrent()
        assertEquals(0, hostController.pendingHostRequests.value.size)
        assertEquals(GuestActionKind.PLAY_TRACK, approvedOnHost.last().action)
        assertEquals("t2", approvedOnHost.last().targetTrack?.trackId)
        assertEquals(GuestActionDecision.APPROVED, feedbackOnGuest.last().decision)

        // 7) Expiry timer removes queued request after requestExpiryMs and sends EXPIRED
        advanceTimeBy(700L)
        guestController.requestGuestAction(GuestActionKind.PAUSE)
        runCurrent()
        assertEquals(1, hostController.pendingHostRequests.value.size)
        advanceTimeBy(5_001L)
        runCurrent()
        assertEquals(0, hostController.pendingHostRequests.value.size)
        assertEquals(GuestActionDecision.EXPIRED, feedbackOnGuest.last().decision)

        hostJob.cancel()
        guestJob.cancel()
        hostController.release()
        guestController.release()
    }

    @Test
    fun proximityScannerRestartsAfterFailedHostStartAndFailedGuestJoin() = runTest {
        val clock = SchedulerClock(testScheduler)
        var scanCollectors = 0
        val scanFlow = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 4)
        val failingHostBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)
            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.failure(IllegalStateException("BLE advertise failed"))
            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = kotlinx.coroutines.flow.flow {
                scanCollectors++
                try {
                    scanFlow.collect { emit(it) }
                } finally {
                    scanCollectors--
                }
            }
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(IllegalStateException("BLE connect failed"))
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit
            override suspend fun close() = Unit
        }

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = failingHostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        controller.setAppForeground(true)
        runCurrent()
        assertEquals(1, scanCollectors)

        // Failed host start must transition to ERROR and restart proximity scanner
        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertEquals(1, scanCollectors)

        // Failed guest join (e.g. BLE_ONLY when host not found / invalid invite) must restart scanner
        controller.joinByInviteUri("invalid-invite")
        runCurrent()
        assertEquals(1, scanCollectors)

        // Failed guest join via unsupported hotspot / missing IP must also restart scanner
        val badHotspotInvite = SyncInvitePayload(
            roomId = "room-bad",
            hostPlatform = "android",
            transportMode = InviteTransportMode.LAN_BONJOUR,
            hostIp = null,
            port = null,
            sessionToken = "tok",
        )
        controller.joinByInviteUri(badHotspotInvite.toUri())
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertEquals(1, scanCollectors)

        controller.release()
    }

    @Test
    fun syncDiscoveryCoordinatorFallsBackSafelyWhenNoLanIpAndHotspotUnsupported() = runTest {
        val coordinatorNoLan = SyncDiscoveryCoordinator(
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            lanIpProvider = { null },
            clock = fixedClock,
            parentScope = backgroundScope,
        )
        val server = LocalSyncHostServer(clock = fixedClock)
        val result = coordinatorNoLan.startHost(
            roomId = "room-hs",
            hostPlatform = "desktop",
            preferBleOnly = false,
            preferHotspot = false,
            hostServer = server,
        )
        assertTrue(result.isSuccess)
        val session = result.getOrThrow()
        assertEquals(InviteTransportMode.LAN_BONJOUR, session.invite.transportMode)
        assertEquals("127.0.0.1", session.invite.hostIp)
        assertNull(session.hotspotInfo)
        assertFalse(session.usedFallbackToLan)
        coordinatorNoLan.stopAll()
    }

    @Test
    fun leaveRoomResetsUiSynchronouslyWhileSlowTeardownRunsOffCallerPath() = runTest {
        val clock = SchedulerClock(testScheduler)
        var isAdvertising = false
        var slowCloseArmed = false
        var closeStarted = 0
        var closeCompleted = 0
        var scanCollectors = 0
        val scanFlow = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 4)

        val slowCloseBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> {
                isAdvertising = true
                return Result.success(Unit)
            }

            override suspend fun startAdvertisingWithBeacon(
                serviceUuid: String,
                handshakePayload: ByteArray,
                beacon: BleProximityBeacon?,
                roomPreviewJson: ByteArray?,
            ): Result<Unit> {
                isAdvertising = true
                return Result.success(Unit)
            }

            override suspend fun stopAdvertising() {
                isAdvertising = false
            }

            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = kotlinx.coroutines.flow.flow {
                scanCollectors++
                try {
                    scanFlow.collect { emit(it) }
                } finally {
                    scanCollectors--
                }
            }

            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("Host does not connect"))

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit

            override suspend fun close() {
                isAdvertising = false
                if (!slowCloseArmed) return
                slowCloseArmed = false
                closeStarted++
                delay(2_000L)
                closeCompleted++
            }
        }

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = slowCloseBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        controller.setAppForeground(true)
        runCurrent()
        assertEquals(1, scanCollectors)

        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertEquals(SyncRole.HOST, controller.state.value.role)
        assertNotNull(controller.state.value.roomId)
        assertTrue(isAdvertising)
        assertEquals(0, scanCollectors)

        slowCloseArmed = true
        // Calling leaveRoom() must reset UI state synchronously (0ms) before teardown runs.
        controller.leaveRoom()
        assertFalse(controller.state.value.isActive)
        assertNull(controller.state.value.role)
        assertNull(controller.state.value.roomId)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)
        assertNull(controller.state.value.inviteUri)
        assertNull(controller.state.value.statusMessage)
        assertEquals(0, closeStarted)
        assertEquals(0, closeCompleted)

        // Start teardown coroutine; close() is still suspended on its 2s delay.
        runCurrent()
        assertEquals(1, closeStarted)
        assertEquals(0, closeCompleted)
        assertFalse(controller.state.value.isActive)

        // Complete slow teardown -> proximity scanner restarts cleanly.
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, closeCompleted)
        assertEquals(1, scanCollectors)

        controller.release()
    }

    @Test
    fun rapidLeaveRoomFollowedByStartHostRoomDoesNotClobberNewRoom() = runTest {
        val clock = SchedulerClock(testScheduler)
        var closeStarted = 0
        var closeCompleted = 0
        var isAdvertising = false
        var slowCloseArmed = false
        var scanCollectors = 0
        val scanFlow = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 4)

        val ble = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)

            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> {
                isAdvertising = true
                return Result.success(Unit)
            }

            override suspend fun startAdvertisingWithBeacon(
                serviceUuid: String,
                handshakePayload: ByteArray,
                beacon: BleProximityBeacon?,
                roomPreviewJson: ByteArray?,
            ): Result<Unit> {
                isAdvertising = true
                return Result.success(Unit)
            }

            override suspend fun stopAdvertising() {
                isAdvertising = false
            }

            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = kotlinx.coroutines.flow.flow {
                scanCollectors++
                try {
                    scanFlow.collect { emit(it) }
                } finally {
                    scanCollectors--
                }
            }

            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("Host does not connect"))

            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit

            override suspend fun close() {
                isAdvertising = false
                if (!slowCloseArmed) return
                slowCloseArmed = false
                closeStarted++
                delay(1_500L)
                closeCompleted++
            }
        }

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u1" },
            clock = clock,
            bleLink = ble,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        controller.setAppForeground(true)
        runCurrent()

        advanceTimeBy(100L)
        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertTrue(isAdvertising)
        val firstRoomId = controller.state.value.roomId
        assertNotNull(firstRoomId)

        slowCloseArmed = true
        // Rapid leaveRoom() immediately followed by startHostRoom() before teardown completes.
        controller.leaveRoom()
        assertFalse(controller.state.value.isActive)
        controller.startHostRoom(preferBleOnly = true)

        runCurrent()
        assertEquals(1, closeStarted)
        assertEquals(0, closeCompleted)

        // Advance past old teardown delay -> new room must start cleanly and stay active/advertising.
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(1, closeCompleted)
        assertTrue(controller.state.value.isActive)
        assertEquals(SyncRole.HOST, controller.state.value.role)
        assertNotNull(controller.state.value.roomId)
        assertTrue(firstRoomId != controller.state.value.roomId)
        assertTrue(isAdvertising)
        assertEquals(0, scanCollectors)

        controller.release()
    }

    @Test
    fun controllerProjectsDjSettingsAndAllDevicesOnlineAndResetsOnLeave() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val initialDj = SyncRoomDjSettings(
            djMix = true,
            djSettings = DjMixSettings(durationSec = 8f),
            crossfade = false,
            crossfadeSecs = 5,
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()

        val hostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "host-u" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            initialDjSettings = initialDj,
        )
        val guestController = SyncRoomController(
            audioPlayer = guestPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "guest-u" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "UA-Ctrl",
                )
            },
        )

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertEquals(initialDj, hostController.state.value.activeRoomDjSettings)
        assertTrue(hostController.state.value.allDevicesOnline)

        guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
        runCurrent()
        assertEquals(initialDj, guestController.state.value.activeRoomDjSettings)
        assertTrue(guestController.state.value.allDevicesOnline)
        assertTrue(hostController.state.value.allDevicesOnline)

        // Updating host DJ settings updates guest UI state
        val updatedDj = SyncRoomDjSettings(djMix = false, crossfade = true, crossfadeSecs = 6)
        hostController.setHostDjSettings(updatedDj)
        runCurrent()
        assertEquals(updatedDj, hostController.state.value.activeRoomDjSettings)
        assertEquals(updatedDj, guestController.state.value.activeRoomDjSettings)

        // Guest going offline flips allDevicesOnline to false on host
        guestController.notifyLocalConnectivityChanged(offlineMode = true, networkAvailable = false)
        runCurrent()
        assertFalse(hostController.state.value.allDevicesOnline)

        // Guest comes back online -> allDevicesOnline becomes true again
        guestController.notifyLocalConnectivityChanged(offlineMode = false, networkAvailable = true)
        runCurrent()
        assertTrue(hostController.state.value.allDevicesOnline)

        // Leaving room resets activeRoomDjSettings and allDevicesOnline
        guestController.leaveRoom()
        hostController.leaveRoom()
        assertNull(guestController.state.value.activeRoomDjSettings)
        assertFalse(guestController.state.value.allDevicesOnline)
        assertNull(hostController.state.value.activeRoomDjSettings)
        assertFalse(hostController.state.value.allDevicesOnline)

        hostController.release()
        guestController.release()
    }

    @Test
    fun onHostTrackPreparedSupportsOnlineStreamAttachAndLocalTransition() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()

        val hostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "host-u" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            initialDjSettings = SyncRoomDjSettings(djMix = true, crossfade = true, crossfadeSecs = 4),
        )
        val guestController = SyncRoomController(
            audioPlayer = guestPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "guest-u" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "UA-$trackId",
                )
            },
        )

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
        runCurrent()

        val trackA = Track(
            id = "tA",
            title = "Wave A",
            artists = "Artist A",
            durationMs = 180_000L,
        )
        val trackB = Track(
            id = "tB",
            title = "Wave B",
            artists = "Artist B",
            durationMs = 200_000L,
        )

        var attachCallbackCalled = false
        hostController.onHostTrackPrepared(
            track = trackA,
            localFilePath = null,
            extension = "mp3",
            startPositionMs = 15_000L,
            autoPlay = true,
            onHostPlayerLoaded = { attachCallbackCalled = true },
            streamUrl = "https://cdn.test/tA.mp3",
            userAgent = "UA-tA",
            alreadyLoadedInHostPlayer = true,
        )
        runCurrent()

        assertTrue(attachCallbackCalled)
        assertEquals(0, hostPlayer.loadCalls)
        assertEquals(1, guestPlayer.loadCalls)
        assertEquals("https://cdn.test/tA.mp3" to "UA-tA", guestPlayer.loadedUrls.single())

        var transitionCallbackCalled = false
        hostController.onHostTrackPrepared(
            track = trackB,
            localFilePath = null,
            extension = "mp3",
            startPositionMs = 2_000L,
            autoPlay = true,
            onHostPlayerLoaded = { transitionCallbackCalled = true },
            streamUrl = "https://cdn.test/tB.mp3",
            userAgent = "UA-tB",
            transitionDurationMs = 4_000L,
            transitionDjMode = true,
        )
        runCurrent()

        assertTrue(transitionCallbackCalled)
        assertEquals(0, hostPlayer.loadCalls)
        assertEquals(1, guestPlayer.loadCalls)
        assertEquals(1, guestPlayer.crossfadeUrls.size)
        assertEquals(Triple("https://cdn.test/tB.mp3", "UA-tB", true), guestPlayer.crossfadeUrls.single())

        hostController.release()
        guestController.release()
    }

    @Test
    fun stickyErrorMessageClearsWhenEngineRecoversToLoadingReadyOrPlaying() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()

        val hostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "host-err" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestController = SyncRoomController(
            audioPlayer = guestPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "guest-err" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                if (trackId == "t-fail") {
                    null
                } else {
                    ResolvedSyncTrack(
                        localUrlOrPath = "https://cdn.test/$trackId.mp3",
                        source = TrackReadySource.ONLINE_STREAM,
                    )
                }
            },
        )

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
        advanceTimeBy(1_000L)
        runCurrent()

        // First track fails on guest -> sets ERROR + errorMessage
        hostController.onHostTrackPrepared(
            track = Track(id = "t-fail", title = "Broken", artists = "Art", durationMs = 100_000L),
            localFilePath = null,
            extension = "mp3",
            streamUrl = "https://cdn.test/t-fail.mp3",
            alreadyLoadedInHostPlayer = true,
        )
        runCurrent()
        assertEquals(SyncSessionPhase.ERROR, guestController.state.value.phase)
        assertNotNull(guestController.state.value.errorMessage)

        // Second track succeeds -> guest transitions to LOADING_TRACK / PLAYING and clears errorMessage
        hostController.onHostTrackPrepared(
            track = Track(id = "t-ok", title = "Recovered", artists = "Art", durationMs = 100_000L),
            localFilePath = null,
            extension = "mp3",
            streamUrl = "https://cdn.test/t-ok.mp3",
            autoPlay = true,
            alreadyLoadedInHostPlayer = true,
        )
        runCurrent()
        assertEquals(SyncSessionPhase.PLAYING, guestController.state.value.phase)
        assertNull(guestController.state.value.errorMessage)

        hostController.release()
        guestController.release()
    }

    @Test
    fun onlineOnlyHostTrackLazilyDownloadsToSyncTempCacheWithDeduplication() = runTest {
        val clock = SchedulerClock(testScheduler)
        val hostPlayer = FakeAudioPlayer()
        val payloadBytes = byteArrayOf(0x49, 0x44, 0x33, 1, 2, 3, 4, 5, 6)
        var httpRequests = 0
        var seenUserAgent: String? = null
        val mockHttpClient = HttpClient(
            MockEngine { request ->
                httpRequests++
                seenUserAgent = request.headers[HttpHeaders.UserAgent]
                respond(
                    content = payloadBytes,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, payloadBytes.size.toString()),
                )
            },
        )

        val hostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "host-online-dl" },
            clock = clock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.test/$trackId.mp3?token=abc",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "YaWave-Host-Transfer/1.0",
                )
            },
            transferHttpClient = mockHttpClient,
        )

        try {
            hostController.startHostRoom(preferBleOnly = false)
            repeat(200) {
                runCurrent()
                if (hostController.state.value.inviteUri != null) return@repeat
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    delay(10L)
                }
            }
            val roomId = hostController.state.value.roomId
            assertNotNull(roomId)
            assertNotNull(hostController.state.value.inviteUri)

            val track = Track(id = "wave-online-1", title = "Wave Stream", artists = "Artist", durationMs = 120_000L)
            hostController.onHostTrackPrepared(
                track = track,
                localFilePath = null,
                extension = "mp3",
                streamUrl = "https://cdn.test/wave-online-1.mp3?token=abc",
                userAgent = "YaWave-Host-Transfer/1.0",
                alreadyLoadedInHostPlayer = true,
            )
            runCurrent()

            // Two concurrent offline-guest transfer requests deduplicate to a single HTTP download
            val results = listOf(
                async { hostController.ensureHostTrackTransferPath("wave-online-1") },
                async { hostController.ensureHostTrackTransferPath("wave-online-1") },
            ).awaitAll()

            val first = results[0]
            val second = results[1]
            assertNotNull(first)
            assertNotNull(second)
            assertTrue(first.first.startsWith("/sync/track/wave-online-1?token="))
            assertEquals(payloadBytes.size.toLong(), first.second)
            assertEquals(payloadBytes.size.toLong(), second.second)
            assertEquals(1, httpRequests)
            assertEquals("YaWave-Host-Transfer/1.0", seenUserAgent)

            val cachedPath = SyncTempCache.createSessionTrackPath(
                sessionId = roomId,
                trackId = "wave-online-1",
                extension = "mp3",
            )
            assertTrue(SyncTempCache.exists(cachedPath))
            assertEquals(payloadBytes.size.toLong(), SyncTempCache.fileSize(cachedPath))

            // Repeated call reuses cached local file without re-downloading
            val third = hostController.ensureHostTrackTransferPath("wave-online-1")
            assertNotNull(third)
            assertEquals(1, httpRequests)
        } finally {
            hostController.release()
            mockHttpClient.close()
        }
    }

    @Test
    fun onHostPreloadNextTrackGuardsTransferRegistrationByAllDevicesOnline() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()

        val hostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "host-preload" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestController = SyncRoomController(
            audioPlayer = guestPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "guest-preload" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                )
            },
        )

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
        runCurrent()
        assertTrue(hostController.state.value.allDevicesOnline)

        val dummyPath = SyncTempCache.createSessionTrackPath("preload-test", "next-1", "mp3")
        SyncTempCache.writeChunk(dummyPath, 0L, byteArrayOf(1, 2, 3, 4), 4)
        try {
            hostController.onHostPreloadNextTrack(
                nextTrack = Track(id = "next-1", title = "Next", artists = "Art", durationMs = 150_000L),
                localFilePath = dummyPath,
                extension = "mp3",
                transitionMode = SyncTransitionMode.CROSSFADE,
                crossfadeDurationMs = 3_000L,
            )
            runCurrent()
            // Ensures preload completed cleanly with allDevicesOnline == true (and no activeHostServer needed)
            assertNull(hostController.state.value.errorMessage)
        } finally {
            SyncTempCache.delete(dummyPath)
            hostController.release()
            guestController.release()
        }
    }

    @Test
    fun preJoinRejectsIncompatibleInviteUriMdnsAndBleProximityCandidateBeforeConnecting() = runTest {
        val clock = SchedulerClock(testScheduler)
        var connectCalls = 0
        val scanFlow = MutableSharedFlow<BleDiscoveredPeer>(extraBufferCapacity = 8)
        val previewJson = Json.encodeToString(
            BleRoomPreviewInfo.serializer(),
            BleRoomPreviewInfo(
                roomCode = "R4ROOM",
                hostName = "Host v4",
                inviteUri = null,
                needsWifi = false,
                roomVersion = 4,
                minCompatibleVersion = 3,
                compatibilityTag = "or4-compat3",
            ),
        ).encodeToByteArray()

        val trackingBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)
            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.success(Unit)
            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = scanFlow.asSharedFlow()
            override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray = previewJson
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> {
                connectCalls++
                return Result.failure(AssertionError("connectAsCentral must not be called for incompatible rooms"))
            }
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit
            override suspend fun close() = Unit
        }

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-precheck" },
            clock = clock,
            bleLink = trackingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )

        // 1) Incompatible invite URI (v=4, minv=3, compat=or4-compat3)
        controller.joinByInviteUri(
            "yawave-sync://v1?v=4&minv=3&compat=or4-compat3&room=room-v4&platform=android&mode=BLE_ONLY&token=tok",
        )
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, controller.state.value.compatibility.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, controller.state.value.compatibility.incompatibilityReason)
        assertEquals(4, controller.state.value.compatibility.incompatiblePeerVersion)
        assertEquals(3, controller.state.value.compatibility.incompatiblePeerMinVersion)
        val err1 = assertNotNull(controller.state.value.errorMessage)
        assertFalse(err1.any { it.isDigit() }, "Error message must not expose version numbers: $err1")
        assertNull(controller.state.value.statusMessage)
        assertEquals(0, connectCalls)

        // 2) Incompatible mDNS service (ver=4, minVer=3, compat=or4-compat3)
        controller.clearError()
        controller.joinNearbyHost(
            MdnsServiceInfo(
                serviceName = "YaWave-v4",
                host = "192.168.1.44",
                port = 8080,
                txtRecords = mapOf(
                    "roomId" to "room-mdns-v4",
                    "platform" to "android",
                    "token" to "tok-mdns",
                    "ver" to "4",
                    "minVer" to "3",
                    "compat" to "or4-compat3",
                ),
            ),
        )
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, controller.state.value.compatibility.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, controller.state.value.compatibility.incompatibilityReason)
        assertNotNull(controller.state.value.errorMessage)
        assertNull(controller.state.value.statusMessage)

        // 3) Incompatible BLE proximity candidate
        controller.setAppForeground(true)
        runCurrent()
        val beaconBytes = BleProximityBeacon(protocolVersion = 4, roomCode = "R4ROOM", flags = 0).encodeToBytes()
        repeat(3) { idx ->
            scanFlow.emit(
                BleDiscoveredPeer(
                    peerId = "peer-v4",
                    name = "YW1:R4ROOM:0",
                    handshakePayload = null,
                    rssiDbm = -45,
                    serviceData = beaconBytes,
                ),
            )
            if (idx < 2) advanceTimeBy(300L)
            runCurrent()
        }
        val candidate = assertNotNull(controller.proximityCandidate.value)
        assertEquals(4, candidate.roomVersion)
        assertEquals(3, candidate.minCompatibleVersion)

        controller.acceptProximityCandidate()
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, controller.state.value.compatibility.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, controller.state.value.compatibility.incompatibilityReason)
        assertEquals(0, connectCalls)

        // 4) Remote too old check via mDNS on a v3 client requiring minVer=2
        val v3Controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-v3" },
            clock = clock,
            bleLink = trackingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 3,
                minCompatibleVersion = 2,
                compatibilityTag = "or3-compat2",
            ),
        )
        v3Controller.joinNearbyHost(
            MdnsServiceInfo(
                serviceName = "YaWave-v1",
                host = "192.168.1.10",
                port = 8080,
                txtRecords = mapOf(
                    "roomId" to "room-v1",
                    "platform" to "android",
                    "token" to "tok-v1",
                    "ver" to "1",
                    "minVer" to "1",
                    "compat" to "or1-compat1",
                ),
            ),
        )
        runCurrent()
        assertFalse(v3Controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, v3Controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, v3Controller.state.value.compatibility.status)
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, v3Controller.state.value.compatibility.incompatibilityReason)

        v3Controller.release()
        controller.release()
    }

    @Test
    fun requestGuestActionReturnsUnsupportedByRoomVersionWhenGuestActionsRestricted() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-no-guest-act" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            initialGuestPermissions = GuestPlaybackPermissions(
                pausePlay = GuestPermissionMode.ALLOW,
                seek = GuestPermissionMode.ALLOW,
                skip = GuestPermissionMode.ALLOW,
                queue = GuestPermissionMode.ALLOW,
            ),
            localCapabilities = OfflineRoomCapabilities(
                supportedFeatures = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES - OfflineRoomFeature.GUEST_ACTIONS,
            ),
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-v2" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )

        val approvedOnHost = mutableListOf<HostApprovedGuestAction>()
        val hostJob = backgroundScope.launch { hostController.hostApprovedActions.collect { approvedOnHost += it } }

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
        runCurrent()

        assertTrue(guestController.state.value.isActive)
        assertEquals(SyncRole.GUEST, guestController.state.value.role)
        val guestCompat = guestController.state.value.compatibility
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, guestCompat.status)
        assertEquals(OfflineRoomVersion.CURRENT_VERSION, guestCompat.effectiveVersion)
        assertFalse(guestCompat.supports(OfflineRoomFeature.GUEST_ACTIONS))
        assertTrue(OfflineRoomFeature.GUEST_ACTIONS in guestCompat.restrictedFeatures)

        val submitResult = guestController.requestGuestAction(GuestActionKind.PLAY)
        assertEquals(GuestRequestSubmitResult.UNSUPPORTED_BY_ROOM_VERSION, submitResult)
        runCurrent()
        assertTrue(hostController.pendingHostRequests.value.isEmpty())
        assertTrue(approvedOnHost.isEmpty())

        guestController.leaveRoom()
        runCurrent()
        assertEquals(RoomCompatibilityStatus.STANDALONE, guestController.state.value.compatibility.status)

        hostJob.cancel()
        hostController.release()
        guestController.release()
    }

    @Test
    fun guestHandshakeIncompatibilityTearsDownGuestSessionAndRestartsScanner() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)

        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-v4" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 4,
                minCompatibleVersion = 3,
                compatibilityTag = "or4-compat3",
            ),
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-v2" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        guestController.setAppForeground(true)
        runCurrent()
        assertEquals(1, blePair.activeScanCollectors)

        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertTrue(hostController.state.value.isActive)

        // Invite claims v1/min1 so pre-join passes, then Ping/Pong reveals host is v4/min3.
        val hostSessionToken = SyncInvitePayload.fromUri(hostController.state.value.inviteUri!!).sessionToken
        val misleadingInvite = SyncInvitePayload(
            protocolVersion = 1,
            roomId = hostController.state.value.roomId ?: "room-v4",
            hostPlatform = "android",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = hostSessionToken,
            minCompatibleVersion = 1,
            compatibilityTag = "or1-compat1",
        )
        guestController.joinByInviteUri(misleadingInvite.toUri())
        runCurrent()

        val state = guestController.state.value
        assertFalse(state.isActive)
        assertNull(state.role)
        assertNull(state.statusMessage)
        assertEquals(SyncSessionPhase.ERROR, state.phase)
        assertFalse(state.compatibility.isCompatible)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, state.compatibility.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, state.compatibility.incompatibilityReason)
        val err2 = assertNotNull(state.errorMessage)
        assertFalse(err2.any { it.isDigit() }, "Error message must not expose version numbers: $err2")
        assertEquals(0, state.connectedPeers)
        assertNull(state.currentTrack)
        assertTrue(state.upcomingTracks.isEmpty())
        assertNull(state.activeRoomDjSettings)
        assertTrue(blePair.guestCloseCalls > 0)
        assertEquals(1, blePair.activeScanCollectors)
        assertEquals(GuestRequestSubmitResult.NOT_GUEST, guestController.requestGuestAction(GuestActionKind.PLAY))

        hostController.release()
        guestController.release()
    }

    @Test
    fun clearErrorAfterIncompatibilityResetsCompatibilityAndPhaseToIdle() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-clear-err" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )

        // 1) Pre-join incompatibility
        controller.joinByInviteUri(
            "yawave-sync://v1?v=4&minv=3&compat=or4-compat3&room=room-v4&platform=android&mode=BLE_ONLY&token=tok",
        )
        runCurrent()
        assertFalse(controller.state.value.compatibility.isCompatible)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertNotNull(controller.state.value.errorMessage)

        controller.clearError()
        assertNull(controller.state.value.errorMessage)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.STANDALONE, controller.state.value.compatibility.status)
        assertTrue(controller.state.value.compatibility.isCompatible)

        // 2) Handshake incompatibility via Ping/Pong
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-clear-v4" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 4,
                minCompatibleVersion = 3,
                compatibilityTag = "or4-compat3",
            ),
        )
        hostController.startHostRoom(preferBleOnly = true)
        runCurrent()
        val hostSessionToken = SyncInvitePayload.fromUri(hostController.state.value.inviteUri!!).sessionToken
        val misleadingInvite = SyncInvitePayload(
            protocolVersion = 1,
            roomId = "room-v4",
            hostPlatform = "android",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = hostSessionToken,
            minCompatibleVersion = 1,
            compatibilityTag = "or1-compat1",
        )
        controller.joinByInviteUri(misleadingInvite.toUri())
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertFalse(controller.state.value.compatibility.isCompatible)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertNotNull(controller.state.value.errorMessage)

        controller.clearError()
        assertNull(controller.state.value.errorMessage)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)
        assertEquals(RoomCompatibilityStatus.STANDALONE, controller.state.value.compatibility.status)
        assertTrue(controller.state.value.compatibility.isCompatible)

        hostController.release()
        controller.release()
    }

    @Test
    fun joinByManualEndpointSkipsPreJoinCheckAndNegotiatesViaPingPong() = runTest {
        val clock = SchedulerClock(testScheduler)
        val nextVersion = OfflineRoomVersion.CURRENT_VERSION + 1
        val v3Caps = OfflineRoomCapabilities(
            roomVersion = nextVersion,
            minCompatibleVersion = nextVersion,
            compatibilityTag = OfflineRoomVersion.formatCompatibilityTag(nextVersion, nextVersion),
        )

        // 1) Compatible v3 host + v3 guest (minCompatibleVersion > CURRENT_VERSION) connects via manual endpoint
        val compatibleHost = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-manual-v3" },
            clock = clock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = v3Caps,
        )
        val v3Guest = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-manual-v3" },
            clock = clock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = v3Caps,
        )

        try {
            compatibleHost.startHostRoom(preferBleOnly = false)
            repeat(200) {
                runCurrent()
                if (compatibleHost.state.value.inviteUri != null) return@repeat
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    delay(10L)
                }
            }
            val hostInvite = SyncInvitePayload.fromUri(compatibleHost.state.value.inviteUri!!)
            val hostIp = assertNotNull(hostInvite.hostIp)
            val hostPort = assertNotNull(hostInvite.port)

            v3Guest.joinByManualEndpoint(hostIp, hostPort, hostInvite.sessionToken)
            repeat(200) {
                runCurrent()
                val st = v3Guest.state.value
                if (st.isActive && st.compatibility.status == RoomCompatibilityStatus.FULL_MATCH) return@repeat
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    delay(10L)
                }
            }

            assertTrue(v3Guest.state.value.isActive)
            assertEquals(SyncRole.GUEST, v3Guest.state.value.role)
            assertEquals(RoomCompatibilityStatus.FULL_MATCH, v3Guest.state.value.compatibility.status)
            assertEquals(v3Caps.roomVersion, v3Guest.state.value.compatibility.effectiveVersion)
            assertNull(v3Guest.state.value.errorMessage)
        } finally {
            v3Guest.release()
            compatibleHost.release()
        }

        // 2) Incompatible v2 host + v3 guest connects past pre-join and tears down on Ping/Pong
        val olderHost = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-manual-v2" },
            clock = clock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        val strictGuest = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-manual-strict" },
            clock = clock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            localCapabilities = v3Caps,
        )

        try {
            olderHost.startHostRoom(preferBleOnly = false)
            repeat(200) {
                runCurrent()
                if (olderHost.state.value.inviteUri != null) return@repeat
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    delay(10L)
                }
            }
            val hostInvite = SyncInvitePayload.fromUri(olderHost.state.value.inviteUri!!)
            val hostIp = assertNotNull(hostInvite.hostIp)
            val hostPort = assertNotNull(hostInvite.port)

            strictGuest.joinByManualEndpoint(hostIp, hostPort, hostInvite.sessionToken)
            repeat(200) {
                runCurrent()
                val st = strictGuest.state.value
                if (!st.isActive && st.phase == SyncSessionPhase.ERROR && !st.compatibility.isCompatible) return@repeat
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    delay(10L)
                }
            }

            val st = strictGuest.state.value
            assertFalse(st.isActive)
            assertNull(st.role)
            assertNull(st.statusMessage)
            assertEquals(SyncSessionPhase.ERROR, st.phase)
            assertFalse(st.compatibility.isCompatible)
            assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, st.compatibility.incompatibilityReason)
            assertNotNull(st.errorMessage)
        } finally {
            strictGuest.release()
            olderHost.release()
        }
    }

    @Test
    fun onHostQueueChangedPropagatesTransitionStartSecAndIsWaveQueueAndResetsOnLeave() = runTest {
        val blePair = InMemoryBlePair()
        val clock = SchedulerClock(testScheduler)
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-q" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-q" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        try {
            hostController.startHostRoom(preferBleOnly = true)
            runCurrent()
            guestController.joinByInviteUri(hostController.state.value.inviteUri!!)
            runCurrent()

            val t1 = Track(id = "t1", title = "One", artists = "A1", durationMs = 180_000L)
            val t2 = Track(id = "t2", title = "Two", artists = "A2", durationMs = 200_000L)
            hostController.onHostQueueChanged(
                currentTrack = t1,
                upcomingTracks = listOf(t2),
                transitionMode = SyncTransitionMode.DJ_MIX,
                crossfadeDurationMs = 10_000L,
                transitionStartSec = 165.5f,
                isWaveQueue = true,
            )
            runCurrent()

            assertEquals(165.5f, hostController.state.value.hostTransitionStartSec)
            assertTrue(hostController.state.value.hostIsWaveQueue)
            assertEquals(165.5f, guestController.state.value.hostTransitionStartSec)
            assertTrue(guestController.state.value.hostIsWaveQueue)

            guestController.leaveRoom()
            runCurrent()
            assertNull(guestController.state.value.hostTransitionStartSec)
            assertFalse(guestController.state.value.hostIsWaveQueue)
            assertNull(guestController.state.value.activeTransitionEvent)

            hostController.leaveRoom()
            runCurrent()
            assertNull(hostController.state.value.hostTransitionStartSec)
            assertFalse(hostController.state.value.hostIsWaveQueue)
            assertNull(hostController.state.value.activeTransitionEvent)
        } finally {
            guestController.release()
            hostController.release()
        }
    }

    @Test
    fun disablingFeatureClearsPreviousHostErrorAndResetsPhase() = runTest {
        val clock = SchedulerClock(testScheduler)
        val failingBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)
            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.failure(IllegalStateException("BLE advertise failed"))
            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(IllegalStateException("BLE connect failed"))
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit
            override suspend fun close() = Unit
        }

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-disable-clear" },
            clock = clock,
            bleLink = failingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            blePermissionsRequester = { SyncPermissionStatus.Granted },
        )

        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertNotNull(controller.state.value.errorMessage)

        controller.setFeatureEnabled(false)
        runCurrent()
        assertFalse(controller.state.value.featureEnabled)
        assertNull(controller.state.value.errorMessage)
        assertFalse(controller.state.value.errorRequiresSettings)
        assertNull(controller.state.value.statusMessage)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)

        controller.release()
    }

    @Test
    fun bleHostPermissionDeniedAndPermanentlyDeniedSetErrorAndSettingsFlag() = runTest {
        val clock = SchedulerClock(testScheduler)
        val blePair = InMemoryBlePair()
        var currentPermissionStatus = SyncPermissionStatus.Denied

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-ble-perm" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            blePermissionsRequester = { currentPermissionStatus },
        )

        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        val deniedMessage = assertNotNull(controller.state.value.errorMessage)
        assertTrue(deniedMessage.contains("Bluetooth"))
        assertFalse(controller.state.value.errorRequiresSettings)

        controller.clearError()
        assertNull(controller.state.value.errorMessage)
        assertFalse(controller.state.value.errorRequiresSettings)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)

        currentPermissionStatus = SyncPermissionStatus.PermanentlyDenied
        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        val permDeniedMessage = assertNotNull(controller.state.value.errorMessage)
        assertTrue(permDeniedMessage.contains("Bluetooth"))
        assertTrue(controller.state.value.errorRequiresSettings)

        controller.clearError()
        assertNull(controller.state.value.errorMessage)
        assertFalse(controller.state.value.errorRequiresSettings)
        assertEquals(SyncSessionPhase.IDLE, controller.state.value.phase)

        controller.release()
    }

    @Test
    fun bleGuestPermissionPermanentlyDeniedReturnsFailedWithSettingsFlag() = runTest {
        val clock = SchedulerClock(testScheduler)
        val blePair = InMemoryBlePair()
        val coordinator = SyncDiscoveryCoordinator(
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            clock = clock,
            parentScope = backgroundScope,
            blePermissionsRequester = { SyncPermissionStatus.PermanentlyDenied },
        )

        val invite = SyncInvitePayload(
            roomId = "room-ble-perm",
            hostPlatform = "android",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = "tok-ble",
        )
        val outcome = coordinator.joinFromInvite(invite)
        assertTrue(outcome is GuestJoinOutcome.Failed)
        assertTrue(outcome.requiresSettings)
        assertTrue(outcome.message.contains("Bluetooth"))

        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-guest-ble-perm" },
            clock = clock,
            bleLink = blePair.guestBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            blePermissionsRequester = { SyncPermissionStatus.PermanentlyDenied },
        )
        controller.joinByInviteUri(invite.toUri())
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(SyncSessionPhase.ERROR, controller.state.value.phase)
        assertTrue(controller.state.value.errorRequiresSettings)
        assertTrue(assertNotNull(controller.state.value.errorMessage).contains("Bluetooth"))

        controller.release()
    }

    @Test
    fun switchingOfflineRoomTransportModeClearsExistingError() = runTest {
        val client = HttpClient(MockEngine { respondOk("{}") })
        val store = AppStore(api = YaMusicApi(client = client), scope = backgroundScope)
        try {
            store.setOfflineRoomEnabled(true)
            store.syncRoomController.joinByInviteUri("invalid-invite")
            assertNotNull(store.syncRoomController.state.value.errorMessage)

            store.setOfflineRoomTransportMode(OfflineRoomTransportMode.WIFI)
            assertNull(store.syncRoomController.state.value.errorMessage)
            assertFalse(store.syncRoomController.state.value.errorRequiresSettings)
            assertEquals(SyncSessionPhase.IDLE, store.syncRoomController.state.value.phase)
        } finally {
            store.release()
            client.close()
        }
    }

    @Test
    fun nonPermissionErrorAfterPermanentBleDenialClearsSettingsFlag() = runTest {
        val clock = SchedulerClock(testScheduler)
        val blePair = InMemoryBlePair()
        val controller = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "u-nonperm-after-perm" },
            clock = clock,
            bleLink = blePair.hostBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
            blePermissionsRequester = { SyncPermissionStatus.PermanentlyDenied },
        )

        controller.startHostRoom(preferBleOnly = true)
        runCurrent()
        assertTrue(controller.state.value.errorRequiresSettings)
        assertNotNull(controller.state.value.errorMessage)

        controller.joinByInviteUri("invalid-invite")
        assertNotNull(controller.state.value.errorMessage)
        assertFalse(controller.state.value.errorRequiresSettings)

        controller.release()
    }

    @Test
    fun wifiHostCreationSkipsProximityBeaconUnlessBlePermissionAlreadyGranted() = runTest {
        var advertiseCalls = 0
        val trackingBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)
            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> {
                advertiseCalls++
                return Result.success(Unit)
            }
            override suspend fun startAdvertisingWithBeacon(
                serviceUuid: String,
                handshakePayload: ByteArray,
                beacon: BleProximityBeacon?,
                roomPreviewJson: ByteArray?,
            ): Result<Unit> {
                advertiseCalls++
                return Result.success(Unit)
            }
            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("unused"))
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit
            override suspend fun close() = Unit
        }

        val coordinatorWithoutBlePerm = SyncDiscoveryCoordinator(
            bleLink = trackingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            lanIpProvider = { "127.0.0.1" },
            clock = fixedClock,
            parentScope = backgroundScope,
            blePermissionGrantedChecker = { false },
        )
        val server1 = LocalSyncHostServer(clock = fixedClock)
        val res1 = coordinatorWithoutBlePerm.startHost(
            roomId = "room-wifi-no-ble",
            hostPlatform = "ios",
            preferBleOnly = false,
            preferHotspot = false,
            hostServer = server1,
        )
        assertTrue(res1.isSuccess)
        assertEquals(0, advertiseCalls)
        coordinatorWithoutBlePerm.stopAll()

        val coordinatorWithBlePerm = SyncDiscoveryCoordinator(
            bleLink = trackingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            lanIpProvider = { "127.0.0.1" },
            clock = fixedClock,
            parentScope = backgroundScope,
            blePermissionGrantedChecker = { true },
        )
        val server2 = LocalSyncHostServer(clock = fixedClock)
        val res2 = coordinatorWithBlePerm.startHost(
            roomId = "room-wifi-with-ble",
            hostPlatform = "ios",
            preferBleOnly = false,
            preferHotspot = false,
            hostServer = server2,
        )
        assertTrue(res2.isSuccess)
        assertEquals(1, advertiseCalls)
        coordinatorWithBlePerm.stopAll()
    }

    @Test
    fun syncDiscoveryRedactsBlePreviewSecretsAndRejectsNonLanHosts() = runTest {
        var capturedPreviewJson: String? = null
        val capturingBle = object : BleLinkAdapter {
            override val isSupported: Boolean = true
            override val incomingGattPackets: Flow<BlePacket> = emptyFlow()
            override val connectedPeerCount: StateFlow<Int> = MutableStateFlow(0)
            override suspend fun startAdvertising(serviceUuid: String, handshakePayload: ByteArray): Result<Unit> =
                Result.success(Unit)
            override suspend fun startAdvertisingWithBeacon(
                serviceUuid: String,
                handshakePayload: ByteArray,
                beacon: BleProximityBeacon?,
                roomPreviewJson: ByteArray?,
            ): Result<Unit> {
                capturedPreviewJson = roomPreviewJson?.decodeToString()
                return Result.success(Unit)
            }
            override suspend fun stopAdvertising() = Unit
            override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = emptyFlow()
            override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> =
                Result.failure(UnsupportedOperationException("unused"))
            override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) = Unit
            override suspend fun close() = Unit
        }

        val coordinator = SyncDiscoveryCoordinator(
            bleLink = capturingBle,
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            lanIpProvider = { "127.0.0.1" },
            clock = fixedClock,
            parentScope = backgroundScope,
            blePermissionsRequester = { SyncPermissionStatus.Granted },
            blePermissionGrantedChecker = { true },
        )

        val server = LocalSyncHostServer(clock = fixedClock)
        val hostSession = coordinator.startHost(
            roomId = "room-secret-check",
            hostPlatform = "android",
            preferBleOnly = false,
            preferHotspot = false,
            hostServer = server,
        ).getOrThrow()

        // SEC-7: Public BLE preview JSON must never contain sessionToken, joinPin, or inviteUri
        val preview = assertNotNull(capturedPreviewJson)
        assertFalse(preview.contains(hostSession.invite.sessionToken), "BLE preview must not leak sessionToken")
        assertFalse(preview.contains("yawave-sync://"), "BLE preview must not leak inviteUri")
        val joinPin = hostSession.endpoint?.joinPin.orEmpty()
        assertEquals(SessionTokenValidator.DEFAULT_PIN_LENGTH, joinPin.length)
        assertFalse(preview.contains(joinPin), "BLE preview must not leak joinPin")

        // SEC-15: Non-LAN host IP in invite must be rejected
        val nonLanOutcome = coordinator.joinFromInvite(
            SyncInvitePayload(
                roomId = "evil-room",
                hostPlatform = "android",
                transportMode = InviteTransportMode.LAN_BONJOUR,
                hostIp = "8.8.8.8",
                port = 41731,
                sessionToken = "tok",
            ),
        )
        assertTrue(nonLanOutcome is GuestJoinOutcome.Failed)

        coordinator.stopAll()
    }

    @Test
    fun joinNearbyHostAuthenticatesWithSixDigitPin() = runTest {
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-pin-test" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-pin-test" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )

        try {
            hostController.startHostRoom(preferBleOnly = false, preferHotspot = false)
            runCurrent()
            repeat(500) {
                val cur = hostController.state.value
                if (cur.roomPin != null && cur.hostEndpointLabel != null) return@repeat
                if (cur.errorMessage != null) {
                    throw AssertionError("Host failed to start: ${cur.errorMessage}")
                }
                withContext(Dispatchers.Default) { delay(20L) }
                runCurrent()
            }
            val hostState = hostController.state.value
            val roomPin = assertNotNull(hostState.roomPin)
            assertEquals(SessionTokenValidator.DEFAULT_PIN_LENGTH, roomPin.length)
            assertTrue(roomPin.all { it in '0'..'9' })
            val endpointLabel = assertNotNull(hostState.hostEndpointLabel)
            val hostIp = endpointLabel.substringBeforeLast(':').removeSurrounding("[", "]")
            val port = endpointLabel.substringAfterLast(':').toInt()
            val roomId = assertNotNull(hostState.roomId)
            val inviteUri = assertNotNull(hostState.inviteUri)
            assertFalse(inviteUri.contains("pin="), "Invite URI must not expose PIN parameter")

            val service = MdnsServiceInfo(
                serviceName = "YaWave-$roomId",
                host = hostIp,
                port = port,
                txtRecords = mapOf(
                    "roomId" to roomId,
                    "platform" to "desktop",
                    "mode" to InviteTransportMode.LAN_BONJOUR.name,
                    "ver" to OfflineRoomVersion.CURRENT_VERSION.toString(),
                    "minVer" to OfflineRoomVersion.MIN_COMPATIBLE_VERSION.toString(),
                    "compat" to OfflineRoomVersion.LOCAL_CAPABILITIES.compatibilityTag,
                ),
            )
            assertNull(service.txtValue("token"))
            assertNull(service.txtValue("pin"))

            // Missing PIN -> error, inactive
            guestController.joinNearbyHost(service)
            runCurrent()
            assertFalse(guestController.state.value.isActive)
            assertEquals("Введите пин-код комнаты с экрана хоста", guestController.state.value.errorMessage)

            // Short PIN -> validation error, inactive
            guestController.clearError()
            guestController.joinNearbyHost(service, pin = "123")
            runCurrent()
            assertFalse(guestController.state.value.isActive)
            assertTrue(guestController.state.value.errorMessage?.contains("6-значный") == true)

            // Wrong PIN -> 401 error, inactive, isVerifyingPin reset
            guestController.clearError()
            val wrongPin = if (roomPin == "000000") "999999" else "000000"
            guestController.joinNearbyHost(service, pin = wrongPin)
            runCurrent()
            repeat(500) {
                val cur = guestController.state.value
                if (!cur.isVerifyingPin && cur.errorMessage != null) return@repeat
                withContext(Dispatchers.Default) { delay(20L) }
                runCurrent()
            }
            assertFalse(guestController.state.value.isActive)
            assertFalse(guestController.state.value.isVerifyingPin)
            assertTrue(
                guestController.state.value.errorMessage?.startsWith("Неверный пин-код") == true,
                "Expected invalid PIN error, got: ${guestController.state.value.errorMessage}",
            )

            // Formatted valid PIN with space -> exchanges for session token and connects as GUEST
            guestController.clearError()
            guestController.joinNearbyHost(service, pin = SessionTokenValidator.formatPinForDisplay(roomPin))
            runCurrent()
            repeat(500) {
                val guestCur = guestController.state.value
                val hostCur = hostController.state.value
                if (guestCur.isActive && guestCur.role == SyncRole.GUEST && hostCur.connectedPeers >= 1) {
                    return@repeat
                }
                if (guestCur.errorMessage != null) {
                    throw AssertionError("Guest failed to join with valid PIN: ${guestCur.errorMessage}")
                }
                withContext(Dispatchers.Default) { delay(20L) }
                runCurrent()
            }
            assertTrue(guestController.state.value.isActive)
            assertEquals(SyncRole.GUEST, guestController.state.value.role)
            assertTrue(hostController.state.value.connectedPeers >= 1)
            assertNull(guestController.state.value.errorMessage)
            assertFalse(guestController.state.value.isVerifyingPin)
        } finally {
            guestController.release()
            hostController.release()
            runCurrent()
        }
    }

    @Test
    fun cancelPendingPinAuthAbortsInFlightExchangeCleanly() = runTest {
        val hostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-cancel-pin" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        val guestController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-cancel-pin" },
            clock = fixedClock,
            bleLink = UnsupportedBleLink(),
            hotspotController = PlatformHotspotController(),
            mdnsDiscovery = PlatformMdnsDiscovery(),
            initialFeatureEnabled = true,
        )
        try {
            hostController.startHostRoom(preferBleOnly = false, preferHotspot = false)
            runCurrent()
            repeat(500) {
                val cur = hostController.state.value
                if (cur.roomPin != null && cur.hostEndpointLabel != null) return@repeat
                if (cur.errorMessage != null) {
                    throw AssertionError("Host failed to start: ${cur.errorMessage}")
                }
                withContext(Dispatchers.Default) { delay(20L) }
                runCurrent()
            }
            val hostState = hostController.state.value
            val roomPin = assertNotNull(hostState.roomPin)
            val endpointLabel = assertNotNull(hostState.hostEndpointLabel)
            val hostIp = endpointLabel.substringBeforeLast(':').removeSurrounding("[", "]")
            val port = endpointLabel.substringAfterLast(':').toInt()
            val roomId = assertNotNull(hostState.roomId)

            val service = MdnsServiceInfo(
                serviceName = "YaWave-$roomId",
                host = hostIp,
                port = port,
                txtRecords = mapOf(
                    "roomId" to roomId,
                    "platform" to "desktop",
                    "mode" to InviteTransportMode.LAN_BONJOUR.name,
                    "ver" to OfflineRoomVersion.CURRENT_VERSION.toString(),
                    "minVer" to OfflineRoomVersion.MIN_COMPATIBLE_VERSION.toString(),
                    "compat" to OfflineRoomVersion.LOCAL_CAPABILITIES.compatibilityTag,
                ),
            )

            guestController.joinNearbyHost(service, pin = roomPin)
            assertTrue(guestController.state.value.isVerifyingPin, "Expected isVerifyingPin=true before cancel")

            guestController.cancelPendingPinAuth()
            assertFalse(guestController.state.value.isVerifyingPin, "Expected isVerifyingPin=false after cancel")

            // Pump scheduler and real time to ensure no stale completion connects silently
            repeat(15) {
                withContext(Dispatchers.Default) { delay(20L) }
                runCurrent()
            }
            assertFalse(guestController.state.value.isActive, "Cancelled PIN auth must not connect guest")
            assertFalse(guestController.state.value.isVerifyingPin)
            assertEquals(0, hostController.state.value.connectedPeers)
        } finally {
            guestController.release()
            hostController.release()
            runCurrent()
        }
    }
}
