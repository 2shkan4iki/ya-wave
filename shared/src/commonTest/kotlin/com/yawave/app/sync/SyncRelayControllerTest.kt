package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.model.Track
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.relay.DEFAULT_SYNC_RELAY_URL
import com.yawave.app.sync.relay.RelayCreatedRoom
import com.yawave.app.sync.relay.RelayResolvedRoom
import com.yawave.app.sync.relay.SyncRelayClient
import com.yawave.app.sync.relay.formatJoinCode
import com.yawave.app.sync.relay.normalizeJoinCode
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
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
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SyncRelayControllerTest {

    private class FakeSyncClock(private val scheduler: TestCoroutineScheduler) : SyncClock {
        override fun nowMs(): Long = scheduler.currentTime
        override fun nowNanos(): Long = scheduler.currentTime * 1_000_000L
    }

    private class MinimalFakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 180f,
                buffering = false,
            )
        }
        override fun play() {
            _state.value = _state.value.copy(status = PlaybackStatus.Playing)
        }
        override fun pause() {
            _state.value = _state.value.copy(status = PlaybackStatus.Paused)
        }
        override fun stop() {
            _state.value = AudioPlaybackState()
        }
        override fun seekTo(positionSec: Float) {
            _state.value = _state.value.copy(positionSec = positionSec)
        }
        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}
    }

    private class FakeSyncRelayClient : SyncRelayClient {
        var createdCount = 0
        val resolvedCodes = mutableListOf<Pair<String, String>>()
        val closedRooms = mutableListOf<Triple<String, String, String>>()
        var nextCreatedRoom = RelayCreatedRoom(
            roomId = "relay-room-1",
            joinCode = "ABCD-EFGH",
            hostToken = "host-secret-1",
            guestToken = "guest-secret-1",
            wsPath = "/v1/rooms/relay-room-1/ws",
            expiresInSec = 120,
        )

        override suspend fun createRoom(
            baseUrl: String,
            maxPeers: Int,
            apiKey: String?,
        ): Result<RelayCreatedRoom> {
            createdCount++
            return Result.success(nextCreatedRoom)
        }

        override suspend fun resolveJoinCode(baseUrl: String, code: String): Result<RelayResolvedRoom> {
            val normalized = normalizeJoinCode(code)
            resolvedCodes += baseUrl to normalized
            return if (normalized == normalizeJoinCode(nextCreatedRoom.joinCode)) {
                Result.success(
                    RelayResolvedRoom(
                        roomId = nextCreatedRoom.roomId,
                        guestToken = nextCreatedRoom.guestToken,
                        wsPath = nextCreatedRoom.wsPath,
                    ),
                )
            } else {
                Result.failure(IllegalStateException("Комната не найдена или уже закрыта"))
            }
        }

        override suspend fun closeRoom(baseUrl: String, roomId: String, hostToken: String): Result<Unit> {
            closedRooms += Triple(baseUrl, roomId, hostToken)
            return Result.success(Unit)
        }
    }

    private class InMemoryRelayHub(private val clock: SyncClock) {
        private val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 256)
        private val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        private val guests = LinkedHashMap<String, InMemoryGuestTransport>()
        private var nextGuestNum = 1
        var lastHostOnExplicitClose: (suspend () -> Unit)? = null
        var lastGuestRelayBaseUrl: String? = null

        fun createHostTransport(onExplicitClose: suspend () -> Unit): RoomTransport {
            lastHostOnExplicitClose = onExplicitClose
            return object : RoomTransport {
                override val kind: TransportKind = TransportKind.REMOTE_RELAY_WEBSOCKET
                override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
                override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

                override suspend fun start() {
                    hostState.value = TransportConnectionState.Connected(
                        peerCount = guests.size,
                        transportKind = kind,
                        connectedPeerIds = guests.keys.toSet(),
                    )
                }

                override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                    val envelope = IncomingSyncEnvelope(
                        senderPeerId = "host",
                        receivedLocalMonoMs = clock.nowMs(),
                        message = message,
                    )
                    if (targetPeerId != null) {
                        guests[targetPeerId]?.emitIncoming(envelope)
                    } else {
                        guests.values.forEach { it.emitIncoming(envelope) }
                    }
                }

                override suspend fun stop() {
                    hostState.value = TransportConnectionState.Disconnected
                    guests.values.toList().forEach { it.simulateHostClosed() }
                    guests.clear()
                    onExplicitClose()
                }
            }
        }

        fun createGuestTransport(baseUrl: String): InMemoryGuestTransport {
            lastGuestRelayBaseUrl = baseUrl
            val peerId = "peer-${nextGuestNum++}"
            return InMemoryGuestTransport(peerId)
        }

        inner class InMemoryGuestTransport(private val peerId: String) : RoomTransport {
            override val kind: TransportKind = TransportKind.REMOTE_RELAY_WEBSOCKET
            private val _state = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
            override val connectionState: StateFlow<TransportConnectionState> = _state.asStateFlow()
            private val _incoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 256)
            override val incoming: Flow<IncomingSyncEnvelope> = _incoming.asSharedFlow()

            suspend fun emitIncoming(envelope: IncomingSyncEnvelope) {
                _incoming.emit(envelope)
            }

            fun simulateHostClosed() {
                _state.value = TransportConnectionState.Failed(
                    message = "Хост закрыл комнату",
                    recoverable = false,
                    hostClosedRoom = true,
                )
            }

            override suspend fun start() {
                guests[peerId] = this
                _state.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                if (hostState.value is TransportConnectionState.Connected) {
                    hostState.value = TransportConnectionState.Connected(
                        peerCount = guests.size,
                        transportKind = kind,
                        connectedPeerIds = guests.keys.toSet(),
                    )
                }
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(
                    IncomingSyncEnvelope(
                        senderPeerId = peerId,
                        receivedLocalMonoMs = clock.nowMs(),
                        message = message,
                    ),
                )
            }

            override suspend fun stop() {
                guests.remove(peerId)
                _state.value = TransportConnectionState.Disconnected
                if (hostState.value is TransportConnectionState.Connected) {
                    hostState.value = TransportConnectionState.Connected(
                        peerCount = guests.size,
                        transportKind = kind,
                        connectedPeerIds = guests.keys.toSet(),
                    )
                }
            }
        }
    }

    @Test
    fun offlineHostCannotStartRemoteRelayRoom() = runTest {
        val clock = FakeSyncClock(testScheduler)
        val relayClient = FakeSyncRelayClient()
        val controller = SyncRoomController(
            audioPlayer = MinimalFakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-uid" },
            clock = clock,
            initialFeatureEnabled = true,
            offlineModeProvider = { true },
            networkAvailableProvider = { true },
            relayClient = relayClient,
        )

        controller.startHostRoom(preferRemoteRelay = true)
        runCurrent()

        assertFalse(controller.state.value.isActive)
        assertEquals(0, relayClient.createdCount)
        assertTrue(controller.state.value.errorMessage?.contains("интернет", ignoreCase = true) == true)
        controller.release()
    }

    @Test
    fun hostCreatesRemoteRoomGuestJoinsByCodeReceivesTrackAndExitsOnHostClose() = runTest {
        val clock = FakeSyncClock(testScheduler)
        val relayClient = FakeSyncRelayClient()
        val hub = InMemoryRelayHub(clock)

        val host = SyncRoomController(
            audioPlayer = MinimalFakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-uid" },
            clock = clock,
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.example/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                )
            },
            relayClient = relayClient,
            relayHostTransportFactory = { _, _, _, onExplicitClose ->
                hub.createHostTransport(onExplicitClose)
            },
        )
        val guest = SyncRoomController(
            audioPlayer = MinimalFakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-uid" },
            clock = clock,
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://cdn.example/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                )
            },
            relayClient = relayClient,
            relayGuestTransportFactory = { baseUrl, _, _ ->
                hub.createGuestTransport(baseUrl)
            },
        )

        host.startHostRoom(preferRemoteRelay = true, hostPlatform = "desktop")
        advanceTimeBy(100)
        runCurrent()

        val hostState = host.state.value
        assertTrue(hostState.isActive)
        assertEquals(SyncRole.HOST, hostState.role)
        assertEquals("relay-room-1", hostState.roomId)
        assertEquals(TransportKind.REMOTE_RELAY_WEBSOCKET, hostState.transportKind)
        assertEquals("ABCD-EFGH", hostState.remoteJoinCode)
        assertEquals("censor.kajitsy.xyz", hostState.hostEndpointLabel)
        assertNull(hostState.roomPin)
        assertNull(hostState.wifiQrPayload)
        val inviteUri = assertNotNull(hostState.inviteUri)
        val parsedInvite = SyncInvitePayload.fromUri(inviteUri)
        assertEquals(InviteTransportMode.REMOTE_RELAY, parsedInvite.transportMode)
        assertEquals("ABCD-EFGH", parsedInvite.joinCode)

        // Guest joins by messy join code ("abcd efgh")
        guest.joinByRemoteCode("abcd efgh")
        advanceTimeBy(500)
        runCurrent()

        val guestState = guest.state.value
        assertTrue(guestState.isActive)
        assertEquals(SyncRole.GUEST, guestState.role)
        assertEquals("relay-room-1", guestState.roomId)
        assertEquals(TransportKind.REMOTE_RELAY_WEBSOCKET, guestState.transportKind)
        assertEquals("censor.kajitsy.xyz", guestState.hostEndpointLabel)
        assertEquals(1, relayClient.resolvedCodes.size)
        assertEquals(DEFAULT_SYNC_RELAY_URL to "ABCDEFGH", relayClient.resolvedCodes.single())

        // Host prepares a track -> cover uses remote coverUrl (not /covers/...) and syncs to guest
        val track = Track(
            id = "track-777",
            title = "Remote Track",
            artists = "Artist",
            durationMs = 180_000L,
            cover = "avatars.yandex.net/get-music-content/1/2/%%",
        )
        host.onHostTrackPrepared(
            track = track,
            localFilePath = null,
            extension = "mp3",
            streamUrl = "https://cdn.example/track-777.mp3",
            autoPlay = false,
        )
        advanceTimeBy(500)
        runCurrent()

        val hostCover = host.state.value.currentTrack?.coverUrlOrLocalPath
        assertNotNull(hostCover)
        assertFalse(hostCover.startsWith("/covers/"), "Remote relay host must not emit local /covers/ path")
        assertEquals("track-777", guest.state.value.currentTrack?.trackId)

        // Host leaves room -> closes room on relay and guest cleanly exits with hostClosedRoom message
        host.leaveRoom()
        advanceTimeBy(300)
        runCurrent()

        assertFalse(host.state.value.isActive)
        assertEquals(1, relayClient.closedRooms.size)
        assertEquals(
            Triple(DEFAULT_SYNC_RELAY_URL, "relay-room-1", "host-secret-1"),
            relayClient.closedRooms.single(),
        )
        assertFalse(guest.state.value.isActive)
        assertEquals(SyncSessionPhase.IDLE, guest.state.value.phase)
        assertTrue(guest.state.value.statusMessage?.contains("закрыл", ignoreCase = true) == true)

        host.release()
        guest.release()
    }

    @Test
    fun guestJoinsRemoteRoomByInviteUriUsesInviteRelayUrl() = runTest {
        val clock = FakeSyncClock(testScheduler)
        val relayClient = FakeSyncRelayClient()
        val hub = InMemoryRelayHub(clock)
        val customRelay = "https://custom-relay.example.org/sync"

        val host = SyncRoomController(
            audioPlayer = MinimalFakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-uid" },
            clock = clock,
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            relayBaseUrlProvider = { customRelay },
            relayClient = relayClient,
            relayHostTransportFactory = { _, _, _, onExplicitClose ->
                hub.createHostTransport(onExplicitClose)
            },
        )
        val guest = SyncRoomController(
            audioPlayer = MinimalFakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "guest-uid" },
            clock = clock,
            initialFeatureEnabled = true,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            relayBaseUrlProvider = { DEFAULT_SYNC_RELAY_URL },
            relayClient = relayClient,
            relayGuestTransportFactory = { baseUrl, _, _ ->
                hub.createGuestTransport(baseUrl)
            },
        )

        host.startHostRoom(preferRemoteRelay = true)
        advanceTimeBy(100)
        runCurrent()

        val uri = assertNotNull(host.state.value.inviteUri)
        guest.joinByInviteUri(uri)
        advanceTimeBy(500)
        runCurrent()

        assertTrue(guest.state.value.isActive)
        assertEquals(customRelay, hub.lastGuestRelayBaseUrl)
        assertEquals("custom-relay.example.org", guest.state.value.hostEndpointLabel)
        assertEquals(formatJoinCode("ABCDEFGH"), host.state.value.remoteJoinCode)

        guest.release()
        host.release()
    }
}
