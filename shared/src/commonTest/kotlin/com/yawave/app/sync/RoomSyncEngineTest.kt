package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DjDeckDspFrame
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.sync.clock.NtpClockSynchronizer
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.engine.DriftCorrectionAction
import com.yawave.app.sync.engine.IncomingGuestActionRequest
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.RoomQueueState
import com.yawave.app.sync.engine.RoomSyncEngine
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTrackResolver
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.engine.SyncTransitionParams
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.SyncEqPresetType
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncTransitionCurve
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class RoomSyncEngineTest {

    private class SchedulerSyncClock(
        private val scheduler: TestCoroutineScheduler,
        private val offsetMs: Long = 0L,
    ) : SyncClock {
        override fun nowMs(): Long = scheduler.currentTime + offsetMs
        override fun nowNanos(): Long = nowMs() * 1_000_000L
    }

    private class InMemoryRoomBus(
        private val hostClock: SyncClock,
        private val guestClock: SyncClock,
    ) {
        private val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)
        private val guestIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)

        val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        val guestState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)

        val sentToGuest = mutableListOf<SyncMessage>()
        val sentToHost = mutableListOf<SyncMessage>()

        val hostTransport: RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                sentToGuest += message
                guestIncoming.emit(
                    IncomingSyncEnvelope(
                        senderPeerId = "host",
                        receivedLocalMonoMs = guestClock.nowMs(),
                        message = message,
                    ),
                )
            }

            override suspend fun stop() {
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        val guestTransport: RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = guestState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncoming.asSharedFlow()

            override suspend fun start() {
                guestState.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                sentToHost += message
                hostIncoming.emit(
                    IncomingSyncEnvelope(
                        senderPeerId = "guest-1",
                        receivedLocalMonoMs = hostClock.nowMs(),
                        message = message,
                    ),
                )
            }

            override suspend fun stop() {
                guestState.value = TransportConnectionState.Disconnected
            }
        }
    }

    private class SyncTestAudioPlayer(
        override val supportsPlaybackRateControl: Boolean = true,
        override val supportsSyncDualDeck: Boolean = true,
        private val clock: SyncClock,
    ) : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        var playCalls = 0
        var pauseCalls = 0
        var playTimestampMs: Long? = null
        val seeksMs = mutableListOf<Long>()
        val rateChanges = mutableListOf<Float>()
        var currentPlaybackRate = 1.0f
        val preparedDeckBUrls = mutableListOf<Pair<String, Float>>()
        var startDeckBCalls = 0
        val transitionFrames = mutableListOf<Pair<DjDeckDspFrame, DjDeckDspFrame>>()
        var completeTransitionCalls = 0
        var cancelTransitionCalls = 0

        private var basePositionMs: Long = 0L
        private var driftOffsetMs: Long = 0L
        private var playStartClockMs: Long? = null

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            basePositionMs = 0L
            driftOffsetMs = 0L
            playStartClockMs = if (autoPlay) clock.nowMs() else null
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 180f,
                audioCodec = if (expectFlac) "flac" else "mp3",
                buffering = false,
            )
        }

        override fun play() {
            playCalls++
            val now = clock.nowMs()
            playTimestampMs = now
            if (playStartClockMs == null) {
                playStartClockMs = now
            }
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            pauseCalls++
            basePositionMs = exactPositionMs()
            driftOffsetMs = 0L
            playStartClockMs = null
            _state.update { it.copy(status = PlaybackStatus.Paused, positionSec = basePositionMs / 1000f) }
        }

        override fun stop() {
            basePositionMs = 0L
            driftOffsetMs = 0L
            playStartClockMs = null
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            val posMs = (positionSec * 1000f).toLong().coerceAtLeast(0L)
            seeksMs += posMs
            basePositionMs = posMs
            driftOffsetMs = 0L
            if (_state.value.status == PlaybackStatus.Playing) {
                playStartClockMs = clock.nowMs()
            }
            _state.update { it.copy(positionSec = positionSec) }
        }

        override fun setVolume(volume: Float) = Unit
        override fun setMuted(muted: Boolean) = Unit
        override fun release() = Unit

        override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
            currentPlaybackRate = rate
            rateChanges += rate
        }

        override fun exactPositionMs(): Long {
            val startMs = playStartClockMs ?: return (basePositionMs + driftOffsetMs).coerceAtLeast(0L)
            val elapsed = (clock.nowMs() - startMs).coerceAtLeast(0L)
            return (basePositionMs + (elapsed * currentPlaybackRate).toLong() + driftOffsetMs).coerceAtLeast(0L)
        }

        override fun estimatedOutputLatencyMs(): Long = 0L

        override fun prepareSyncDeckB(url: String, cueInSec: Float, expectFlac: Boolean) {
            preparedDeckBUrls += url to cueInSec
        }

        override fun startSyncDeckB() {
            startDeckBCalls++
        }

        override fun applySyncTransitionFrame(
            outgoing: DjDeckDspFrame,
            incoming: DjDeckDspFrame,
            outgoingRateMultiplier: Float,
            incomingRateMultiplier: Float,
            incomingGainTrim: Float,
        ) {
            transitionFrames += outgoing to incoming
        }

        override fun completeSyncTransition() {
            completeTransitionCalls++
        }

        override fun cancelSyncTransition(keepIncoming: Boolean) {
            cancelTransitionCalls++
        }

        fun injectDriftMs(deltaMs: Long) {
            driftOffsetMs += deltaMs
        }
    }

    @Test
    fun fullHostToGuestSyncFlowLoadReadyScheduledPlayHeartbeatPauseSeek() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guestClock)

        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack {
                val source = if (role == SyncRole.HOST) {
                    TrackReadySource.LOCAL_CACHE
                } else {
                    TrackReadySource.DOWNLOADED_FROM_HOST
                }
                return ResolvedSyncTrack(
                    localUrlOrPath = "file:///cache/${track.trackId}.${track.audioExtension}",
                    source = source,
                    expectFlac = track.audioExtension == "flac",
                )
            }
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(
                transport = bus.guestTransport,
                clock = guestClock,
                interPingDelayMs = 0L,
            ),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        // 1. Guest clock synced to +5000 ms offset
        assertTrue(guestEngine.state.value.clockSync.isSynced)
        assertEquals(5_000L, guestEngine.state.value.clockSync.offsetMs)

        // 2. LOAD_TRACK -> READY
        val track = SyncTrackMetadata(
            trackId = "track-101",
            title = "Midnight Sync",
            artists = "YaWave",
            durationMs = 180_000L,
            fileSizeBytes = 4_200_000L,
            audioExtension = "mp3",
            transferPath = "/sync/track-101.mp3",
        )
        hostEngine.hostLoadTrack(track, startPositionMs = 0L)
        runCurrent()

        assertEquals(SyncSessionPhase.READY, hostEngine.state.value.phase)
        assertEquals(SyncSessionPhase.READY, guestEngine.state.value.phase)
        assertEquals(setOf("guest-1"), hostEngine.state.value.readyPeerIds)
        val readyMsg = assertIs<SyncMessage.Ready>(bus.sentToHost.last { it is SyncMessage.Ready })
        assertEquals(TrackReadySource.DOWNLOADED_FROM_HOST, readyMsg.source)

        // 3. SCHEDULED_PLAY (leadTime = 400 ms)
        hostEngine.hostPlay(leadTimeMs = 400L)
        runCurrent()

        assertEquals(SyncSessionPhase.PLAYING, hostEngine.state.value.phase)
        assertEquals(SyncSessionPhase.PLAYING, guestEngine.state.value.phase)
        assertEquals(1, hostPlayer.playCalls)
        assertEquals(1, guestPlayer.playCalls)
        // Both started at the exact same physical instant (hostMono = guestMono + 5000)
        assertEquals(hostPlayer.playTimestampMs!! - 5_000L, guestPlayer.playTimestampMs)

        // 4. HEARTBEAT drift correction: inject -60ms lag on guest -> AdjustRate > 1.0f
        guestPlayer.injectDriftMs(-60L)
        advanceTimeBy(1_000L)
        runCurrent()

        val rateAction = assertIs<DriftCorrectionAction.AdjustRate>(guestEngine.state.value.lastCorrectionAction)
        assertTrue(rateAction.rate > 1.0f)
        assertTrue(guestPlayer.rateChanges.last() > 1.0f)

        // Inject large -300ms drift -> HardSeek
        guestPlayer.injectDriftMs(-300L)
        advanceTimeBy(1_000L)
        runCurrent()

        assertIs<DriftCorrectionAction.HardSeek>(guestEngine.state.value.lastCorrectionAction)
        assertTrue(guestPlayer.seeksMs.isNotEmpty())
        assertEquals(1.0f, guestPlayer.currentPlaybackRate)

        // 5. PAUSE
        hostEngine.hostPause()
        runCurrent()

        assertEquals(SyncSessionPhase.PAUSED, hostEngine.state.value.phase)
        assertEquals(SyncSessionPhase.PAUSED, guestEngine.state.value.phase)
        assertEquals(1, hostPlayer.pauseCalls)
        assertEquals(1, guestPlayer.pauseCalls)

        // 6. SEEK with resumeAfterSeek = true
        hostEngine.hostSeek(targetPositionMs = 45_000L, leadTimeMs = 150L, resumeAfterSeek = true)
        runCurrent()

        assertEquals(SyncSessionPhase.PLAYING, hostEngine.state.value.phase)
        assertEquals(SyncSessionPhase.PLAYING, guestEngine.state.value.phase)
        assertTrue(hostPlayer.seeksMs.contains(45_000L))
        assertTrue(guestPlayer.seeksMs.contains(45_000L))
        assertEquals(2, hostPlayer.playCalls)
        assertEquals(2, guestPlayer.playCalls)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun hostQueueSyncDeliversUpdatesAndRebroadcastsOnNewPeerConnect() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(
                transport = bus.guestTransport,
                clock = guestClock,
                interPingDelayMs = 0L,
            ),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val initialQueue = RoomQueueState(
            currentTrack = SyncTrackMetadata(
                trackId = "t-1",
                title = "Current Song",
                artists = "Artist One",
                durationMs = 210_000L,
                fileSizeBytes = 3_000_000L,
                audioExtension = "mp3",
                coverUrlOrLocalPath = "/covers/t-1",
            ),
            upcomingTracks = listOf(
                SyncTrackMetadata(
                    trackId = "t-2",
                    title = "Next Song",
                    artists = "Artist Two",
                    durationMs = 185_000L,
                    fileSizeBytes = 0L,
                    audioExtension = "mp3",
                    coverUrlOrLocalPath = "/covers/t-2",
                ),
            ),
            transitionMode = SyncTransitionMode.CROSSFADE,
            crossfadeDurationMs = 5_000L,
        )

        hostEngine.hostUpdateQueueState(initialQueue)
        runCurrent()

        assertEquals(initialQueue, hostEngine.queueState.value)
        assertEquals(initialQueue, guestEngine.queueState.value)

        val sentBeforeJoin = bus.sentToGuest.count { it is SyncMessage.QueueSync }
        assertEquals(1, sentBeforeJoin)

        // Simulate a second peer connecting (peerCount increases 1 -> 2)
        bus.hostState.value = TransportConnectionState.Connected(
            peerCount = 2,
            transportKind = TransportKind.LOCAL_WIFI_WEBSOCKET,
        )
        runCurrent()

        val sentAfterPeerCountIncrease = bus.sentToGuest.count { it is SyncMessage.QueueSync }
        assertEquals(2, sentAfterPeerCountIncrease)

        // Simulate a peer ("guest-2") sending a Ping before receiving the snapshot
        bus.guestTransport.send(SyncMessage.Ping(seq = 99L, clientSendMonoMs = 500L))
        // Note: bus.guestTransport uses senderPeerId = "guest-1" which hasn't acked version 1 via Ping yet,
        // so Ping also ensures delivery to peers that haven't received the snapshot via Ping.
        runCurrent()
        val sentAfterPing = bus.sentToGuest.count { it is SyncMessage.QueueSync }
        assertEquals(3, sentAfterPing)

        // Repeated Ping from the same peer does not spam QueueSync again for the same snapshot version
        bus.guestTransport.send(SyncMessage.Ping(seq = 100L, clientSendMonoMs = 510L))
        runCurrent()
        assertEquals(3, bus.sentToGuest.count { it is SyncMessage.QueueSync })

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun lookaheadPreloadScheduledTransitionCompletionAndHeartbeatFreeze() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, supportsSyncDualDeck = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, supportsSyncDualDeck = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack(
                    localUrlOrPath = "file:///cache/${track.trackId}.${track.audioExtension}",
                    source = if (role == SyncRole.HOST) TrackReadySource.LOCAL_CACHE else TrackReadySource.DOWNLOADED_FROM_HOST,
                )
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(
                transport = bus.guestTransport,
                clock = guestClock,
                interPingDelayMs = 0L,
            ),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val trackA = SyncTrackMetadata(
            trackId = "t-a",
            title = "Track A",
            artists = "Artist A",
            durationMs = 120_000L,
            fileSizeBytes = 1_000_000L,
            audioExtension = "mp3",
            transferPath = "/sync/t-a.mp3",
        )
        val trackB = SyncTrackMetadata(
            trackId = "t-b",
            title = "Track B",
            artists = "Artist B",
            durationMs = 150_000L,
            fileSizeBytes = 1_200_000L,
            audioExtension = "mp3",
            transferPath = "/sync/t-b.mp3",
        )

        hostEngine.hostLoadTrack(trackA)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        // 1. Lookahead preload
        hostEngine.hostPreloadNextTrack(
            nextTrack = trackB,
            transitionMode = SyncTransitionMode.DJ_MIX,
            crossfadeDurationMs = 1_000L,
            cueInMs = 2_000L,
        )
        runCurrent()

        assertEquals("t-b", hostEngine.state.value.preloadedNextTrackId)
        assertEquals("t-b", guestEngine.state.value.preloadedNextTrackId)
        assertEquals(setOf("guest-1"), hostEngine.state.value.nextTrackReadyPeers)
        assertEquals(listOf("file:///cache/t-b.mp3" to 2.0f), hostPlayer.preparedDeckBUrls)
        assertEquals(listOf("file:///cache/t-b.mp3" to 2.0f), guestPlayer.preparedDeckBUrls)

        // 2. Schedule transition 200ms in the future for 1000ms
        val startHostMonoMs = hostClock.nowMs() + 200L
        hostEngine.hostScheduleTransition(
            SyncTransitionParams(
                fromTrackId = "t-a",
                toTrackId = "t-b",
                transitionStartHostMonoMs = startHostMonoMs,
                durationMs = 1_000L,
                deckBCueInMs = 2_000L,
                deckBStartRate = 0.95f,
                deckBEndRate = 1.0f,
                curveType = SyncTransitionCurve.EQUAL_POWER,
                eqPresetType = SyncEqPresetType.BASS_SWAP,
            ),
        )
        runCurrent()
        assertTrue(hostEngine.state.value.isTransitionActive)
        assertTrue(guestEngine.state.value.isTransitionActive)

        // Advance past start into middle of transition; inject large drift on guest to verify heartbeat freeze
        guestPlayer.injectDriftMs(-500L)
        val rateChangesBefore = guestPlayer.rateChanges.size
        val seeksBefore = guestPlayer.seeksMs.size
        advanceTimeBy(700L)
        runCurrent()

        assertEquals(1, hostPlayer.startDeckBCalls)
        assertEquals(1, guestPlayer.startDeckBCalls)
        assertTrue(hostPlayer.transitionFrames.isNotEmpty())
        assertTrue(guestPlayer.transitionFrames.isNotEmpty())
        // Heartbeat drift-correction on outgoing Deck A must be frozen while transition is active
        assertEquals(rateChangesBefore, guestPlayer.rateChanges.size)
        assertEquals(seeksBefore, guestPlayer.seeksMs.size)

        // Advance past completion (total 1200ms + margin)
        advanceTimeBy(600L)
        runCurrent()

        assertFalse(hostEngine.state.value.isTransitionActive)
        assertFalse(guestEngine.state.value.isTransitionActive)
        assertEquals(1, hostPlayer.completeTransitionCalls)
        assertEquals(1, guestPlayer.completeTransitionCalls)
        assertEquals("t-b", hostEngine.state.value.currentTrack?.trackId)
        assertEquals("t-b", guestEngine.state.value.currentTrack?.trackId)

        // Subsequent heartbeats carry new trackId "t-b"
        val heartbeatsForB = bus.sentToGuest.filterIsInstance<SyncMessage.Heartbeat>().filter { it.trackId == "t-b" }
        advanceTimeBy(1_000L)
        runCurrent()
        val heartbeatsAfter = bus.sentToGuest.filterIsInstance<SyncMessage.Heartbeat>().filter { it.trackId == "t-b" }
        assertTrue(heartbeatsAfter.size > heartbeatsForB.size)

        // Transition promotion assigns a fresh "transition-..." commandId distinct from outgoing LoadTrack's commandId,
        // so a subsequent Ping with seq > 1 triggers catch-up LoadTrack for track B rather than skipping it.
        val outgoingLoadCmdId = bus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().first { it.trackId == "t-a" }.commandId
        bus.sentToGuest.clear()
        bus.guestTransport.send(SyncMessage.Ping(seq = 99L, clientSendMonoMs = guestClock.nowMs()))
        runCurrent()
        val catchupForB = bus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().lastOrNull { it.trackId == "t-b" }
        assertTrue(catchupForB != null, "Expected catch-up LoadTrack for promoted track t-b")
        assertTrue(catchupForB.commandId.startsWith("catchup-transition-"))
        assertFalse(catchupForB.commandId.contains(outgoingLoadCmdId))

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun cancelTransitionAbortsMidFadeOnHostAndGuest() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, supportsSyncDualDeck = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, supportsSyncDualDeck = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(
                transport = bus.guestTransport,
                clock = guestClock,
                interPingDelayMs = 0L,
            ),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val trackA = SyncTrackMetadata("t-a", "A", "Art", 120_000L, 100L, "mp3")
        val trackB = SyncTrackMetadata("t-b", "B", "Art", 120_000L, 100L, "mp3")

        hostEngine.hostLoadTrack(trackA)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 50L)
        runCurrent()

        hostEngine.hostPreloadNextTrack(trackB, SyncTransitionMode.CROSSFADE, 4_000L)
        runCurrent()

        hostEngine.hostScheduleTransition(
            SyncTransitionParams(
                fromTrackId = "t-a",
                toTrackId = "t-b",
                transitionStartHostMonoMs = hostClock.nowMs() + 100L,
                durationMs = 4_000L,
            ),
        )
        advanceTimeBy(500L)
        runCurrent()

        assertTrue(hostEngine.state.value.isTransitionActive)
        assertTrue(guestEngine.state.value.isTransitionActive)

        hostEngine.hostCancelTransition(reason = "manual")
        runCurrent()

        assertFalse(hostEngine.state.value.isTransitionActive)
        assertFalse(guestEngine.state.value.isTransitionActive)
        assertEquals(1, hostPlayer.cancelTransitionCalls)
        assertEquals(1, guestPlayer.cancelTransitionCalls)
        assertEquals(0, hostPlayer.completeTransitionCalls)
        assertEquals(0, guestPlayer.completeTransitionCalls)
        assertEquals("t-a", hostEngine.state.value.currentTrack?.trackId)
        assertEquals("t-a", guestEngine.state.value.currentTrack?.trackId)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun guestPermissionsSyncAndActionRequestResponseRoundTrip() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(
                transport = bus.guestTransport,
                clock = guestClock,
                interPingDelayMs = 0L,
            ),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        val incomingRequests = mutableListOf<IncomingGuestActionRequest>()
        val responses = mutableListOf<SyncMessage.GuestActionResponse>()
        val reqJob = backgroundScope.launch { hostEngine.incomingGuestRequests.collect { incomingRequests += it } }
        val respJob = backgroundScope.launch { guestEngine.guestActionResponses.collect { responses += it } }

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val updatedPerms = GuestPlaybackPermissions(
            pausePlay = GuestPermissionMode.ALLOW,
            seek = GuestPermissionMode.DENY,
            skip = GuestPermissionMode.ASK,
            queue = GuestPermissionMode.ALLOW,
        )
        hostEngine.hostUpdateGuestPermissions(updatedPerms)
        runCurrent()

        assertEquals(updatedPerms, hostEngine.guestPermissions.value)
        assertEquals(updatedPerms, guestEngine.guestPermissions.value)

        // Late-joining peer count increase also triggers GuestPermissionsSync
        val permsCountBefore = bus.sentToGuest.count { it is SyncMessage.GuestPermissionsSync }
        bus.hostState.value = TransportConnectionState.Connected(
            peerCount = 2,
            transportKind = TransportKind.LOCAL_WIFI_WEBSOCKET,
        )
        runCurrent()
        assertTrue(bus.sentToGuest.count { it is SyncMessage.GuestPermissionsSync } > permsCountBefore)

        val sent = guestEngine.guestRequestAction(
            requestId = "req-play-1",
            requesterName = "Alice",
            action = GuestActionKind.PLAY,
        )
        runCurrent()
        assertTrue(sent)
        assertEquals(1, incomingRequests.size)
        assertEquals("guest-1", incomingRequests[0].senderPeerId)
        assertEquals("req-play-1", incomingRequests[0].request.requestId)
        assertEquals("Alice", incomingRequests[0].request.requesterName)

        hostEngine.hostRespondToGuestAction(
            targetPeerId = "guest-1",
            requestId = "req-play-1",
            action = GuestActionKind.PLAY,
            decision = GuestActionDecision.APPROVED,
        )
        runCurrent()
        assertEquals(1, responses.size)
        assertEquals("req-play-1", responses[0].requestId)
        assertEquals(GuestActionDecision.APPROVED, responses[0].decision)

        reqJob.cancel()
        respJob.cancel()
        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun lateJoinTrackCatchUpSendsTargetedLoadAndPlayOrPauseWithoutDisruptingExistingPeer() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guest1Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val guest2Clock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)

        val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)
        val guestIncomingByPeer = mapOf(
            "guest-1" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
            "guest-2" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
        )
        val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        val guestStates = mapOf(
            "guest-1" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
            "guest-2" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
        )
        val targetedSentToGuests = mutableListOf<Pair<String?, SyncMessage>>()

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                targetedSentToGuests += targetPeerId to message
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-1") guest1Clock else guest2Clock
                    guestIncomingByPeer[targetPeerId]?.emit(
                        IncomingSyncEnvelope(
                            senderPeerId = "host",
                            receivedLocalMonoMs = c.nowMs(),
                            message = message,
                        ),
                    )
                } else {
                    guestIncomingByPeer["guest-1"]?.emit(
                        IncomingSyncEnvelope("host", guest1Clock.nowMs(), message),
                    )
                    if (guestStates["guest-2"]?.value is TransportConnectionState.Connected) {
                        guestIncomingByPeer["guest-2"]?.emit(
                            IncomingSyncEnvelope("host", guest2Clock.nowMs(), message),
                        )
                    }
                }
            }

            override suspend fun stop() {
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        fun guestTransport(peerId: String, clock: SyncClock): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                val connectedPeers = guestStates.values.count { it.value is TransportConnectionState.Connected }
                hostState.value = TransportConnectionState.Connected(peerCount = connectedPeers, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(
                    IncomingSyncEnvelope(
                        senderPeerId = peerId,
                        receivedLocalMonoMs = hostClock.nowMs(),
                        message = message,
                    ),
                )
            }

            override suspend fun stop() {
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
            }
        }

        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = hostClock)
        val guest1Player = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guest1Clock)
        val guest2Player = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guest2Clock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val hostEngine = RoomSyncEngine(
            transport = hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val g1Transport = guestTransport("guest-1", guest1Clock)
        val g2Transport = guestTransport("guest-2", guest2Clock)
        val guest1Engine = RoomSyncEngine(
            transport = g1Transport,
            audioPlayer = guest1Player,
            trackResolver = resolver,
            clock = guest1Clock,
            clockSynchronizer = NtpClockSynchronizer(g1Transport, guest1Clock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )
        val guest2Engine = RoomSyncEngine(
            transport = g2Transport,
            audioPlayer = guest2Player,
            trackResolver = resolver,
            clock = guest2Clock,
            clockSynchronizer = NtpClockSynchronizer(g2Transport, guest2Clock, interPingDelayMs = 0L),
            localPeerId = "guest-2",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guest1Engine.start(SyncRole.GUEST)
        runCurrent()

        val track = SyncTrackMetadata(
            trackId = "track-catchup",
            title = "Late Join",
            artists = "YaWave",
            durationMs = 180_000L,
            fileSizeBytes = 2_000_000L,
            audioExtension = "mp3",
            transferPath = "/sync/track-catchup.mp3",
        )
        hostEngine.hostLoadTrack(track)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()
        advanceTimeBy(1_500L)
        runCurrent()

        val g1PlayCallsBefore = guest1Player.playCalls
        val g1PauseCallsBefore = guest1Player.pauseCalls
        targetedSentToGuests.clear()

        // Guest 2 joins mid-playback
        guest2Engine.start(SyncRole.GUEST)
        runCurrent()
        // Advance past catch-up lead time (250ms)
        advanceTimeBy(300L)
        runCurrent()

        assertEquals("track-catchup", guest2Engine.state.value.currentTrack?.trackId)
        assertEquals(SyncSessionPhase.PLAYING, guest2Engine.state.value.phase)
        assertEquals(1, guest2Player.playCalls)
        assertTrue(targetedSentToGuests.any { it.first == "guest-2" && it.second is SyncMessage.LoadTrack })
        assertTrue(targetedSentToGuests.any { it.first == "guest-2" && it.second is SyncMessage.ScheduledPlay })
        assertFalse(targetedSentToGuests.any { it.first == "guest-1" && it.second is SyncMessage.LoadTrack })
        // Existing guest-1 playback must not be interrupted
        assertEquals(g1PlayCallsBefore, guest1Player.playCalls)
        assertEquals(g1PauseCallsBefore, guest1Player.pauseCalls)

        // Now pause host, disconnect guest-2, and reconnect guest-2 to test paused catch-up
        hostEngine.hostPause()
        runCurrent()
        guest2Engine.stop()
        hostState.value = TransportConnectionState.Connected(peerCount = 1, transportKind = TransportKind.LOCAL_WIFI_WEBSOCKET)
        runCurrent()

        targetedSentToGuests.clear()
        val guest2PlayerRejoin = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guest2Clock)
        val guest2EngineRejoin = RoomSyncEngine(
            transport = g2Transport,
            audioPlayer = guest2PlayerRejoin,
            trackResolver = resolver,
            clock = guest2Clock,
            clockSynchronizer = NtpClockSynchronizer(g2Transport, guest2Clock, interPingDelayMs = 0L),
            localPeerId = "guest-2",
            parentScope = backgroundScope,
        )
        guest2EngineRejoin.start(SyncRole.GUEST)
        runCurrent()

        assertEquals("track-catchup", guest2EngineRejoin.state.value.currentTrack?.trackId)
        assertEquals(SyncSessionPhase.PAUSED, guest2EngineRejoin.state.value.phase)
        assertTrue(targetedSentToGuests.any { it.first == "guest-2" && it.second is SyncMessage.Pause })

        hostEngine.stop()
        guest1Engine.stop()
        guest2EngineRejoin.stop()
    }
}
