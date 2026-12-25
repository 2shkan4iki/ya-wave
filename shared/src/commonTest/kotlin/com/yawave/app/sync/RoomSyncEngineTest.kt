package com.yawave.app.sync

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DjDeckDspFrame
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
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
import com.yawave.app.sync.guest.LocalTrackFetcher
import com.yawave.app.sync.guest.OfflineSyncTrackResolver
import com.yawave.app.sync.guest.SyncTempCache
import com.yawave.app.sync.host.HostServerEndpoint
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.SyncEqPresetType
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.SyncTransitionCurve
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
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

    private data class CrossfadeInvocation(
        val url: String,
        val userAgent: String,
        val expectFlac: Boolean,
        val durationSec: Float,
        val djMode: Boolean,
        val djSettings: DjMixSettings? = null,
        val seekToSec: Float = 0f,
    )

    private class SyncTestAudioPlayer(
        override val supportsPlaybackRateControl: Boolean = true,
        override val supportsSyncDualDeck: Boolean = true,
        private val clock: SyncClock,
    ) : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        var loadCalls = 0
        val loadUrls = mutableListOf<String>()
        val loadUserAgents = mutableListOf<String>()
        val loadExpectFlac = mutableListOf<Boolean>()
        val loadAutoPlayFlags = mutableListOf<Boolean>()
        val crossfadeCalls = mutableListOf<CrossfadeInvocation>()
        var playCalls = 0
        var pauseCalls = 0
        var stopCalls = 0
        var playTimestampMs: Long? = null
        val seeksMs = mutableListOf<Long>()
        val rateChanges = mutableListOf<Float>()
        val preservePitchChanges = mutableListOf<Boolean>()
        var currentPlaybackRate = 1.0f
        val preparedDeckBUrls = mutableListOf<Pair<String, Float>>()
        val preparedDeckBExpectFlac = mutableListOf<Boolean>()
        val playbackEvents = mutableListOf<String>()
        var startDeckBCalls = 0
        val transitionFrames = mutableListOf<Pair<DjDeckDspFrame, DjDeckDspFrame>>()
        var completeTransitionCalls = 0
        var cancelTransitionCalls = 0

        private var basePositionMs: Long = 0L
        private var driftOffsetMs: Long = 0L
        private var playStartClockMs: Long? = null

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadCalls++
            loadUrls += url
            loadUserAgents += userAgent
            loadExpectFlac += expectFlac
            loadAutoPlayFlags += autoPlay
            playbackEvents += "load(autoPlay=$autoPlay)"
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

        override fun crossfadeTo(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            durationSec: Float,
            djMode: Boolean,
        ) {
            crossfadeCalls += CrossfadeInvocation(
                url = url,
                userAgent = userAgent,
                expectFlac = expectFlac,
                durationSec = durationSec,
                djMode = djMode,
            )
            basePositionMs = 0L
            driftOffsetMs = 0L
            playStartClockMs = clock.nowMs()
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Playing,
                positionSec = 0f,
                durationSec = 180f,
                audioCodec = if (expectFlac) "flac" else "mp3",
                buffering = false,
            )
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
            crossfadeCalls += CrossfadeInvocation(
                url = url,
                userAgent = userAgent,
                expectFlac = expectFlac,
                durationSec = durationSec,
                djMode = djMode,
                djSettings = djSettings,
                seekToSec = seekToSec,
            )
            basePositionMs = (seekToSec * 1000f).toLong().coerceAtLeast(0L)
            driftOffsetMs = 0L
            playStartClockMs = clock.nowMs()
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Playing,
                positionSec = seekToSec,
                durationSec = 180f,
                audioCodec = if (expectFlac) "flac" else "mp3",
                buffering = false,
            )
        }

        override fun play() {
            playCalls++
            playbackEvents += "play"
            val now = clock.nowMs()
            playTimestampMs = now
            if (playStartClockMs == null) {
                playStartClockMs = now
            }
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            pauseCalls++
            playbackEvents += "pause"
            basePositionMs = exactPositionMs()
            driftOffsetMs = 0L
            playStartClockMs = null
            _state.update { it.copy(status = PlaybackStatus.Paused, positionSec = basePositionMs / 1000f) }
        }

        override fun stop() {
            stopCalls++
            basePositionMs = 0L
            driftOffsetMs = 0L
            playStartClockMs = null
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            val posMs = (positionSec * 1000f).toLong().coerceAtLeast(0L)
            seeksMs += posMs
            playbackEvents += "seekTo($posMs)"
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
            preservePitchChanges += preservePitch
        }

        override fun exactPositionMs(): Long {
            val startMs = playStartClockMs ?: return (basePositionMs + driftOffsetMs).coerceAtLeast(0L)
            val elapsed = (clock.nowMs() - startMs).coerceAtLeast(0L)
            return (basePositionMs + (elapsed * currentPlaybackRate).toLong() + driftOffsetMs).coerceAtLeast(0L)
        }

        override fun estimatedOutputLatencyMs(): Long = 0L

        override fun prepareSyncDeckB(url: String, cueInSec: Float, expectFlac: Boolean) {
            preparedDeckBUrls += url to cueInSec
            preparedDeckBExpectFlac += expectFlac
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

        // 4. HEARTBEAT drift correction: advance past 1.5s settle grace and confirm with 2 samples
        guestPlayer.injectDriftMs(-60L)
        advanceTimeBy(1_600L)
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()

        val rateAction = assertIs<DriftCorrectionAction.AdjustRate>(guestEngine.state.value.lastCorrectionAction)
        assertTrue(rateAction.rate > 1.0f)
        assertTrue(guestPlayer.rateChanges.last() > 1.0f)
        assertTrue(
            guestPlayer.preservePitchChanges.isNotEmpty() && guestPlayer.preservePitchChanges.all { !it },
            "Sync drift rate adjustments must use varispeed resampling (preservePitch = false) to avoid WSOLA buzzing",
        )

        // Inject large -300ms drift -> HardSeek after 2 consecutive samples
        guestPlayer.injectDriftMs(-300L)
        advanceTimeBy(2_000L)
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

    @Test
    fun allOnlineRoomOmitsTransferPathAndGuestResolvesOnlineStream() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 3_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        val uid = "test-online-room-${testScheduler.currentTime}"
        OfflineMusicStore.clearAccount(uid)
        val sessionId = "session-online-1"
        var mockFetchHits = 0
        val mockFetcher = LocalTrackFetcher(
            httpClient = HttpClient(
                MockEngine {
                    mockFetchHits++
                    respond(
                        content = byteArrayOf(1, 2, 3),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, "3"),
                    )
                },
            ),
            ownsHttpClient = true,
        )

        val hostResolver = OfflineSyncTrackResolver(
            accountUid = uid,
            sessionId = sessionId,
            endpointProvider = { null },
            trackFetcher = mockFetcher,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://stream.host.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "YaWave-Host/1.0",
                )
            },
        )
        val guestResolver = OfflineSyncTrackResolver(
            accountUid = uid,
            sessionId = sessionId,
            endpointProvider = { HostServerEndpoint("127.0.0.1", 8080, "tok") },
            trackFetcher = mockFetcher,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://stream.guest.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "YaWave-Guest/2.0",
                )
            },
        )

        var lazyTransferCalled = false
        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = hostResolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            ensureHostTrackTransferPath = {
                lazyTransferCalled = true
                "/sync/track/lazy" to 1234L
            },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = guestResolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        try {
            hostEngine.start(SyncRole.HOST)
            guestEngine.start(SyncRole.GUEST)
            runCurrent()

            assertTrue(bus.sentToHost.any { it is SyncMessage.PeerStatus && it.canStreamOnline })
            assertTrue(hostEngine.allDevicesOnline.value)

            val track = SyncTrackMetadata(
                trackId = "track-online-1",
                title = "Cloud Beats",
                artists = "Stream Artist",
                durationMs = 180_000L,
                fileSizeBytes = 5_000_000L,
                audioExtension = "mp3",
                transferPath = "/sync/track/track-online-1?token=should-strip",
            )
            hostEngine.hostLoadTrack(track)
            runCurrent()

            val sentLoad = bus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().last()
            assertNull(sentLoad.transferPath)
            assertEquals(0L, sentLoad.fileSizeBytes)
            assertFalse(lazyTransferCalled)
            assertEquals(0, mockFetchHits)

            assertEquals("https://stream.host.test/track-online-1.mp3", hostPlayer.loadUrls.last())
            assertEquals("YaWave-Host/1.0", hostPlayer.loadUserAgents.last())
            assertEquals("https://stream.guest.test/track-online-1.mp3", guestPlayer.loadUrls.last())
            assertEquals("YaWave-Guest/2.0", guestPlayer.loadUserAgents.last())

            val ready = bus.sentToHost.last { it is SyncMessage.Ready } as SyncMessage.Ready
            assertEquals(TrackReadySource.ONLINE_STREAM, ready.source)
        } finally {
            hostEngine.stop()
            guestEngine.stop()
            hostResolver.releaseAll()
            guestResolver.releaseAll()
            SyncTempCache.clearSession(sessionId)
            OfflineMusicStore.clearAccount(uid)
        }
    }

    @Test
    fun offlineGuestPrefersLocalCacheAndFallsBackToLazyHostTransfer() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        val guestUid = "test-offline-guest-${testScheduler.currentTime}"
        val hostUid = "test-online-host-${testScheduler.currentTime}"
        OfflineMusicStore.clearAccount(guestUid)
        OfflineMusicStore.clearAccount(hostUid)
        val sessionId = "session-offline-fallback"
        val payloadBytes = byteArrayOf(0x49, 0x44, 0x33, 1, 2, 3, 4, 5)
        var mockFetchHits = 0
        val mockFetcher = LocalTrackFetcher(
            httpClient = HttpClient(
                MockEngine {
                    mockFetchHits++
                    respond(
                        content = payloadBytes,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payloadBytes.size.toString()),
                    )
                },
            ),
            ownsHttpClient = true,
        )

        // Save "cached-track" locally for guest
        OfflineMusicStore.saveTrack(
            meta = OfflineTrackMeta(
                id = "cached-track",
                title = "Cached Song",
                artists = "Local Artist",
                fileName = "cached-track.mp3",
                sizeBytes = payloadBytes.size.toLong(),
                owners = setOf(OfflineTrackOwner.Manual),
                accountUid = guestUid,
            ),
            bytes = payloadBytes,
        )

        var guestOfflineMode = true
        var guestNetworkAvailable = false

        val hostResolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///host/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }
        val guestResolver = OfflineSyncTrackResolver(
            accountUid = guestUid,
            sessionId = sessionId,
            endpointProvider = { HostServerEndpoint("127.0.0.1", 8080, "tok") },
            trackFetcher = mockFetcher,
            offlineModeProvider = { guestOfflineMode },
            networkAvailableProvider = { guestNetworkAvailable },
            onlineStreamResolver = { trackId ->
                if (trackId == "cached-track") {
                    ResolvedSyncTrack("https://should-not-be-used", TrackReadySource.ONLINE_STREAM)
                } else {
                    null
                }
            },
        )

        val lazyRequests = mutableListOf<String>()
        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = hostResolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            ensureHostTrackTransferPath = { trackId ->
                lazyRequests += trackId
                "/sync/track/$trackId?token=lazy" to payloadBytes.size.toLong()
            },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = guestResolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { guestOfflineMode },
            networkAvailableProvider = { guestNetworkAvailable },
        )

        try {
            // 1. Even when online, OfflineSyncTrackResolver prioritizes LOCAL_CACHE if downloaded.
            guestOfflineMode = false
            guestNetworkAvailable = true
            val cachedOnlineRes = guestResolver.resolveTrack(
                SyncTrackMetadata(
                    trackId = "cached-track",
                    title = "Cached Song",
                    artists = "Local Artist",
                    durationMs = 100_000L,
                    fileSizeBytes = 0L,
                    audioExtension = "mp3",
                    transferPath = "/sync/track/cached-track",
                ),
                SyncRole.GUEST,
            )
            assertEquals(TrackReadySource.LOCAL_CACHE, cachedOnlineRes.source)
            assertEquals(0, mockFetchHits)

            // 2. When online stream returns null and transferPath is present, guest falls back to DOWNLOADED_FROM_HOST.
            val onlineFallbackRes = guestResolver.resolveTrack(
                SyncTrackMetadata(
                    trackId = "fallback-track",
                    title = "Fallback",
                    artists = "Art",
                    durationMs = 100_000L,
                    fileSizeBytes = payloadBytes.size.toLong(),
                    audioExtension = "mp3",
                    transferPath = "/sync/track/fallback-track",
                ),
                SyncRole.GUEST,
            )
            assertEquals(TrackReadySource.DOWNLOADED_FROM_HOST, onlineFallbackRes.source)
            assertEquals(1, mockFetchHits)

            // 3. Host starts playing "remote-only-for-guest" while no offline guests exist (transferPath stripped).
            //    Then offline guest joins -> host lazily registers transferPath on PeerStatus/Ping and guest downloads it.
            guestOfflineMode = true
            guestNetworkAvailable = false
            hostEngine.start(SyncRole.HOST)
            runCurrent()
            assertTrue(hostEngine.allDevicesOnline.value)

            hostEngine.hostAttachCurrentTrack(
                track = SyncTrackMetadata(
                    trackId = "lazy-track",
                    title = "Lazy Transfer",
                    artists = "Host",
                    durationMs = 120_000L,
                    fileSizeBytes = 0L,
                    audioExtension = "mp3",
                    transferPath = null,
                ),
                positionMs = 10_000L,
                isPlaying = true,
            )
            runCurrent()

            guestEngine.start(SyncRole.GUEST)
            runCurrent()
            advanceTimeBy(300L)
            runCurrent()

            assertFalse(hostEngine.allDevicesOnline.value)
            assertTrue("lazy-track" in lazyRequests)
            assertEquals(2, mockFetchHits)
            val ready = bus.sentToHost.last { it is SyncMessage.Ready } as SyncMessage.Ready
            assertEquals("lazy-track", ready.trackId)
            assertEquals(TrackReadySource.DOWNLOADED_FROM_HOST, ready.source)
            assertEquals(SyncSessionPhase.PLAYING, guestEngine.state.value.phase)
        } finally {
            hostEngine.stop()
            guestEngine.stop()
            guestResolver.releaseAll()
            SyncTempCache.clearSession(sessionId)
            OfflineMusicStore.clearAccount(guestUid)
            OfflineMusicStore.clearAccount(hostUid)
        }
    }

    @Test
    fun lateJoinCatchUpAfterHostAttachCurrentTrackSyncsWithoutReloadingHost() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 4_000L)
        val guest1Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val guest2Clock = SchedulerSyncClock(testScheduler, offsetMs = 1_500L)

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

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-1") guest1Clock else guest2Clock
                    guestIncomingByPeer[targetPeerId]?.emit(
                        IncomingSyncEnvelope("host", c.nowMs(), message),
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

        fun guestTransport(peerId: String): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                val connectedPeers = guestStates.values.count { it.value is TransportConnectionState.Connected }
                hostState.value = TransportConnectionState.Connected(peerCount = connectedPeers, transportKind = kind)
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(IncomingSyncEnvelope(peerId, hostClock.nowMs(), message))
            }

            override suspend fun stop() {
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
            }
        }

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guest1Player = SyncTestAudioPlayer(clock = guest1Clock)
        val guest2Player = SyncTestAudioPlayer(clock = guest2Clock)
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
        val g1Transport = guestTransport("guest-1")
        val g2Transport = guestTransport("guest-2")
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

        // Simulate Wave already playing on Host player BEFORE room attaches the track
        hostPlayer.load("file:///cache/wave-track.mp3", autoPlay = true)
        hostPlayer.seekTo(32f)
        val hostLoadCallsBeforeAttach = hostPlayer.loadCalls

        hostEngine.start(SyncRole.HOST)
        guest1Engine.start(SyncRole.GUEST)
        runCurrent()

        val waveTrack = SyncTrackMetadata(
            trackId = "wave-track",
            title = "Wave Live",
            artists = "YaWave",
            durationMs = 200_000L,
            fileSizeBytes = 3_000_000L,
            audioExtension = "mp3",
            transferPath = "/sync/wave-track",
        )
        hostEngine.hostAttachCurrentTrack(
            track = waveTrack,
            positionMs = 32_000L,
            isPlaying = true,
        )
        runCurrent()

        // Host player was NOT reloaded
        assertEquals(hostLoadCallsBeforeAttach, hostPlayer.loadCalls)
        assertEquals(SyncSessionPhase.PLAYING, hostEngine.state.value.phase)
        assertEquals(SyncSessionPhase.PLAYING, guest1Engine.state.value.phase)
        assertTrue(guest1Player.seeksMs.contains(32_000L))

        val g1LoadsBeforeG2 = guest1Player.loadCalls
        advanceTimeBy(1_000L)
        runCurrent()

        // Guest 2 joins mid-playback -> catches up without disrupting Host or Guest 1
        guest2Engine.start(SyncRole.GUEST)
        runCurrent()
        advanceTimeBy(300L)
        runCurrent()

        assertEquals(hostLoadCallsBeforeAttach, hostPlayer.loadCalls)
        assertEquals(g1LoadsBeforeG2, guest1Player.loadCalls)
        assertEquals("wave-track", guest2Engine.state.value.currentTrack?.trackId)
        assertEquals(SyncSessionPhase.PLAYING, guest2Engine.state.value.phase)

        hostEngine.stop()
        guest1Engine.stop()
        guest2Engine.stop()
    }

    @Test
    fun djSettingsSyncAndHostNotifyLocalTransitionCrossfadeAndClearOnStop() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack(
                    localUrlOrPath = "https://stream.test/${track.trackId}.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    userAgent = "YaWave-DJ/1.0",
                )
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val djRoomSettings = SyncRoomDjSettings(
            djMix = true,
            djSettings = DjMixSettings(durationSec = 6f),
            crossfade = false,
            crossfadeSecs = 5,
        )
        hostEngine.hostUpdateDjSettings(djRoomSettings)
        runCurrent()

        assertEquals(djRoomSettings, hostEngine.roomDjSettings.value)
        assertEquals(djRoomSettings, guestEngine.roomDjSettings.value)

        val trackA = SyncTrackMetadata("dj-a", "Deck A", "DJ", 180_000L, 0L, "mp3")
        val trackB = SyncTrackMetadata("dj-b", "Deck B", "DJ", 180_000L, 0L, "mp3")
        val trackC = SyncTrackMetadata("dj-c", "Deck C", "DJ", 180_000L, 0L, "mp3")

        hostEngine.hostLoadTrack(trackA)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()
        assertEquals(1, hostPlayer.loadCalls)
        assertEquals(1, guestPlayer.loadCalls)

        // Host performs local DJ mix transition -> guest uses crossfadeTo(djMode = true)
        hostEngine.hostNotifyLocalTransition(
            track = trackB,
            startPositionMs = 4_000L,
            transitionDurationMs = 6_000L,
            djMode = true,
            isPlaying = true,
        )
        runCurrent()

        assertEquals(1, hostPlayer.loadCalls) // Host was NOT reloaded
        assertEquals(1, guestPlayer.loadCalls) // Guest did NOT use load(), used crossfadeTo()
        assertEquals(1, guestPlayer.crossfadeCalls.size)
        val djCall = guestPlayer.crossfadeCalls[0]
        assertEquals("https://stream.test/dj-b.mp3", djCall.url)
        assertEquals("YaWave-DJ/1.0", djCall.userAgent)
        assertTrue(djCall.djMode)
        assertEquals(6.0f, djCall.durationSec)
        assertTrue(djCall.seekToSec >= 4.0f)
        assertEquals(SyncSessionPhase.PLAYING, guestEngine.state.value.phase)

        // Drift injected during the 6s transition window must NOT trigger drift correction
        guestPlayer.injectDriftMs(-500L)
        val ratesBefore = guestPlayer.rateChanges.size
        val seeksBefore = guestPlayer.seeksMs.size
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(ratesBefore, guestPlayer.rateChanges.size)
        assertEquals(seeksBefore, guestPlayer.seeksMs.size)

        // Advance past localTransitionUntilMonoMs (6s + 300ms) -> switch to simple crossfade mode
        advanceTimeBy(4_000L)
        runCurrent()
        val crossfadeOnly = SyncRoomDjSettings(djMix = false, crossfade = true, crossfadeSecs = 4)
        hostEngine.hostUpdateDjSettings(crossfadeOnly)
        runCurrent()
        assertEquals(crossfadeOnly, guestEngine.roomDjSettings.value)

        hostEngine.hostNotifyLocalTransition(
            track = trackC,
            startPositionMs = 0L,
            transitionDurationMs = 4_000L,
            djMode = false,
            isPlaying = true,
        )
        runCurrent()

        assertEquals(2, guestPlayer.crossfadeCalls.size)
        val cfCall = guestPlayer.crossfadeCalls[1]
        assertEquals("https://stream.test/dj-c.mp3", cfCall.url)
        assertFalse(cfCall.djMode)
        assertEquals(4.0f, cfCall.durationSec)

        // Stopping engines clears roomDjSettings
        hostEngine.stop()
        guestEngine.stop()
        assertNull(hostEngine.roomDjSettings.value)
        assertNull(guestEngine.roomDjSettings.value)
    }

    @Test
    fun hostFlacWithGuestMp3PreservesGuestExpectFlacFalseInLoadPreloadAndLocalCache() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        val guestUid = "test-flac-mismatch-${testScheduler.currentTime}"
        OfflineMusicStore.clearAccount(guestUid)
        val sessionId = "session-flac-mismatch"
        val mockFetcher = LocalTrackFetcher(
            httpClient = HttpClient(
                MockEngine {
                    respond(
                        content = byteArrayOf(1, 2, 3),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, "3"),
                    )
                },
            ),
            ownsHttpClient = true,
        )

        val hostResolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack(
                    localUrlOrPath = "https://stream.host.test/${track.trackId}.flac",
                    source = TrackReadySource.ONLINE_STREAM,
                    expectFlac = true,
                )
        }
        val guestOnlineResolver = OfflineSyncTrackResolver(
            accountUid = guestUid,
            sessionId = sessionId,
            endpointProvider = { null },
            trackFetcher = mockFetcher,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack(
                    localUrlOrPath = "https://stream.guest.test/$trackId.mp3",
                    source = TrackReadySource.ONLINE_STREAM,
                    expectFlac = false,
                )
            },
        )

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = hostResolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = guestOnlineResolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        try {
            hostEngine.start(SyncRole.HOST)
            guestEngine.start(SyncRole.GUEST)
            runCurrent()

            val flacTrack = SyncTrackMetadata(
                trackId = "flac-host-1",
                title = "Lossless Host",
                artists = "Artist",
                durationMs = 180_000L,
                fileSizeBytes = 30_000_000L,
                audioExtension = "flac",
            )
            hostEngine.hostLoadTrack(flacTrack)
            runCurrent()

            assertTrue(hostPlayer.loadExpectFlac.last())
            assertFalse(guestPlayer.loadExpectFlac.last())

            val nextFlacTrack = SyncTrackMetadata(
                trackId = "flac-host-2",
                title = "Next Lossless",
                artists = "Artist",
                durationMs = 180_000L,
                fileSizeBytes = 30_000_000L,
                audioExtension = "flac",
            )
            hostEngine.hostPreloadNextTrack(
                nextTrack = nextFlacTrack,
                transitionMode = SyncTransitionMode.DJ_MIX,
                crossfadeDurationMs = 4_000L,
            )
            runCurrent()

            assertTrue(hostPlayer.preparedDeckBExpectFlac.last())
            assertFalse(guestPlayer.preparedDeckBExpectFlac.last())

            // Also verify OfflineSyncTrackResolver uses actual local cache file extension (.mp3) over host's .flac
            OfflineMusicStore.saveTrack(
                meta = OfflineTrackMeta(
                    id = "local-mp3-track",
                    title = "Local MP3",
                    artists = "Artist",
                    fileName = "local-mp3-track.mp3",
                    sizeBytes = 4L,
                    owners = setOf(OfflineTrackOwner.Manual),
                    accountUid = guestUid,
                ),
                bytes = byteArrayOf(1, 2, 3, 4),
            )
            val cachedResolved = guestOnlineResolver.resolveTrack(
                flacTrack.copy(trackId = "local-mp3-track"),
                SyncRole.GUEST,
            )
            assertEquals(TrackReadySource.LOCAL_CACHE, cachedResolved.source)
            assertFalse(cachedResolved.expectFlac)
        } finally {
            hostEngine.stop()
            guestEngine.stop()
            guestOnlineResolver.releaseAll()
            SyncTempCache.clearSession(sessionId)
            OfflineMusicStore.clearAccount(guestUid)
        }
    }

    @Test
    fun partialDisconnectPrunesOfflinePeerFromPeerOnlineStatusAndRestoresAllOnline() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guest1Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val guest2Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)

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
        val connectedPeers = linkedSetOf<String>()

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-1") guest1Clock else guest2Clock
                    guestIncomingByPeer[targetPeerId]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                } else {
                    for (peer in connectedPeers) {
                        val c = if (peer == "guest-1") guest1Clock else guest2Clock
                        guestIncomingByPeer[peer]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                    }
                }
            }

            override suspend fun stop() {
                connectedPeers.clear()
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        fun guestTransport(peerId: String): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                connectedPeers += peerId
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(IncomingSyncEnvelope(peerId, hostClock.nowMs(), message))
            }

            override suspend fun stop() {
                connectedPeers -= peerId
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }
        }

        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }
        val hostEngine = RoomSyncEngine(
            transport = hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val g1Transport = guestTransport("guest-1")
        val g2Transport = guestTransport("guest-2")
        val guest1Engine = RoomSyncEngine(
            transport = g1Transport,
            audioPlayer = SyncTestAudioPlayer(clock = guest1Clock),
            trackResolver = resolver,
            clock = guest1Clock,
            clockSynchronizer = NtpClockSynchronizer(g1Transport, guest1Clock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guest2Engine = RoomSyncEngine(
            transport = g2Transport,
            audioPlayer = SyncTestAudioPlayer(clock = guest2Clock),
            trackResolver = resolver,
            clock = guest2Clock,
            clockSynchronizer = NtpClockSynchronizer(g2Transport, guest2Clock, interPingDelayMs = 0L),
            localPeerId = "guest-2",
            parentScope = backgroundScope,
            offlineModeProvider = { true },
            networkAvailableProvider = { false },
        )

        hostEngine.start(SyncRole.HOST)
        guest1Engine.start(SyncRole.GUEST)
        runCurrent()
        assertTrue(hostEngine.allDevicesOnline.value)

        guest2Engine.start(SyncRole.GUEST)
        runCurrent()
        assertFalse(hostEngine.allDevicesOnline.value)

        // Partial disconnect: offline guest-2 leaves, online guest-1 remains
        guest2Engine.stop()
        runCurrent()
        assertTrue(hostEngine.allDevicesOnline.value)

        hostEngine.stop()
        guest1Engine.stop()
    }

    @Test
    fun hostLoadTrackPopulatesLazyTransferPathWhenOfflineGuestJoinsMidLoad() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        val resolveStarted = CompletableDeferred<Unit>()
        val allowResolveFinish = CompletableDeferred<Unit>()

        val hostResolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack {
                resolveStarted.complete(Unit)
                allowResolveFinish.await()
                return ResolvedSyncTrack("https://stream.host.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
            }
        }
        val guestResolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///downloaded/${track.trackId}.mp3", TrackReadySource.DOWNLOADED_FROM_HOST)
        }

        val lazyRequests = mutableListOf<String>()
        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = hostResolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            ensureHostTrackTransferPath = { trackId ->
                lazyRequests += trackId
                "/sync/track/$trackId?token=midload" to 9_999L
            },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = guestResolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { true },
            networkAvailableProvider = { false },
        )

        hostEngine.start(SyncRole.HOST)
        runCurrent()
        assertTrue(hostEngine.allDevicesOnline.value)

        val loadJob = launch {
            hostEngine.hostLoadTrack(
                SyncTrackMetadata(
                    trackId = "race-track",
                    title = "Race Track",
                    artists = "Artist",
                    durationMs = 180_000L,
                    fileSizeBytes = 0L,
                    audioExtension = "mp3",
                    transferPath = null,
                ),
            )
        }
        resolveStarted.await()

        // Offline guest connects mid-load before buildHostLoadTrackMessage executes
        guestEngine.start(SyncRole.GUEST)
        runCurrent()
        assertFalse(hostEngine.allDevicesOnline.value)

        allowResolveFinish.complete(Unit)
        runCurrent()
        loadJob.join()

        val sentLoad = bus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().last()
        assertEquals(listOf("race-track"), lazyRequests)
        assertEquals("/sync/track/race-track?token=midload", sentLoad.transferPath)
        assertEquals(9_999L, sentLoad.fileSizeBytes)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun guestStandardCrossfadeForwardsSeekToSecAndAutoPlayLoadsPausedSeeksThenPlays() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        var resolveDelayMs = 0L
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack {
                if (role == SyncRole.GUEST && resolveDelayMs > 0L) {
                    delay(resolveDelayMs)
                }
                return ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
            }
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        // 1. Standard crossfade (djMix = false, crossfade = true) forwards seekToSec
        hostEngine.hostUpdateDjSettings(SyncRoomDjSettings(djMix = false, crossfade = true, crossfadeSecs = 5))
        runCurrent()

        val trackA = SyncTrackMetadata("cf-a", "Track A", "Art", 180_000L, 0L, "mp3")
        val trackB = SyncTrackMetadata("cf-b", "Track B", "Art", 180_000L, 0L, "mp3")
        hostEngine.hostAttachCurrentTrack(trackA, positionMs = 5_000L, isPlaying = true)
        runCurrent()

        guestPlayer.playbackEvents.clear()
        resolveDelayMs = 500L
        hostEngine.hostNotifyLocalTransition(
            track = trackB,
            startPositionMs = 12_000L,
            transitionDurationMs = 5_000L,
            djMode = false,
            isPlaying = true,
        )
        advanceTimeBy(600L)
        runCurrent()

        assertEquals(1, guestPlayer.crossfadeCalls.size)
        val cfCall = guestPlayer.crossfadeCalls.single()
        assertFalse(cfCall.djMode)
        assertNotNull(cfCall.djSettings)
        assertEquals(12.5f, cfCall.seekToSec)

        // 2. Non-transition autoPlayOnReady = true loads with autoPlay=false, seeks with elapsed resolve time, then plays
        advanceTimeBy(6_000L)
        runCurrent()
        hostEngine.hostUpdateDjSettings(SyncRoomDjSettings(djMix = false, crossfade = false))
        runCurrent()

        guestPlayer.playbackEvents.clear()
        resolveDelayMs = 1_500L
        val trackC = SyncTrackMetadata("ap-c", "Track C", "Art", 180_000L, 0L, "mp3")
        hostEngine.hostAttachCurrentTrack(trackC, positionMs = 10_000L, isPlaying = true)
        advanceTimeBy(1_600L)
        runCurrent()

        assertFalse(guestPlayer.loadAutoPlayFlags.last())
        assertEquals(listOf("load(autoPlay=false)", "seekTo(11500)", "play"), guestPlayer.playbackEvents)
        assertEquals(PlaybackStatus.Playing, guestPlayer.state.value.status)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun v2GuestWithV1HostDowngradesToV1GatesFeaturesAndMapsOnlineReadySource() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)

        val uid = "test-v2g-v1h-${testScheduler.currentTime}"
        OfflineMusicStore.clearAccount(uid)
        val sessionId = "session-v2g-v1h"
        SyncTempCache.clearSession(sessionId)
        var fetchHits = 0
        val payloadBytes = byteArrayOf(0x49, 0x44, 0x33, 10, 20, 30)
        val mockFetcher = LocalTrackFetcher(
            httpClient = HttpClient(
                MockEngine.create {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler {
                        fetchHits++
                        respond(
                            content = payloadBytes,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentLength, payloadBytes.size.toString()),
                        )
                    }
                },
            ),
            ownsHttpClient = true,
        )

        val hostResolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///host/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        lateinit var guestEngineRef: RoomSyncEngine
        val guestResolver = OfflineSyncTrackResolver(
            accountUid = uid,
            sessionId = sessionId,
            endpointProvider = { HostServerEndpoint("127.0.0.1", 8080, "tok") },
            trackFetcher = mockFetcher,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            onlineStreamResolver = { trackId ->
                ResolvedSyncTrack("https://stream.guest.test/$trackId.mp3", TrackReadySource.ONLINE_STREAM)
            },
            allowOnlineStreamProvider = {
                guestEngineRef.compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
            },
        )

        // Simulate pre-versioning legacy host
        val v1HostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = hostResolver,
            clock = hostClock,
            localPeerId = "host-v1",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyPreVersioningCapabilities(),
        )
        // Real v2 guest
        val v2GuestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = guestResolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-v2",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        guestEngineRef = v2GuestEngine

        try {
            v1HostEngine.start(SyncRole.HOST)
            v2GuestEngine.start(SyncRole.GUEST)
            runCurrent()

            val guestCompat = v2GuestEngine.compatibility.value
            assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, guestCompat.status)
            assertEquals(1, guestCompat.effectiveVersion)
            assertFalse(guestCompat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
            assertFalse(guestCompat.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
            assertTrue(guestCompat.supports(OfflineRoomFeature.CORE_PLAYBACK))
            assertEquals(guestCompat, v2GuestEngine.state.value.compatibility)

            // Guest must NOT send PeerStatus when host doesn't support ONLINE_STREAM_SYNC
            assertFalse(bus.sentToHost.any { it is SyncMessage.PeerStatus })
            v2GuestEngine.reportLocalConnectivity(offlineMode = false, networkAvailable = true)
            runCurrent()
            assertFalse(bus.sentToHost.any { it is SyncMessage.PeerStatus })

            // Guest resolver must skip online stream and download from v1 host
            val trackA = SyncTrackMetadata(
                trackId = "v1h-track-a",
                title = "Track A",
                artists = "Artist",
                durationMs = 120_000L,
                fileSizeBytes = payloadBytes.size.toLong(),
                audioExtension = "mp3",
                transferPath = "/sync/track/v1h-track-a.mp3",
            )
            v1HostEngine.hostLoadTrack(trackA)
            runCurrent()
            assertEquals(1, fetchHits)
            val readyA = bus.sentToHost.last { it is SyncMessage.Ready } as SyncMessage.Ready
            assertEquals(TrackReadySource.DOWNLOADED_FROM_HOST, readyA.source)

            // Even if a custom resolver returns ONLINE_STREAM, guest maps Ready.source to LOCAL_CACHE for v1 host wire safety
            v2GuestEngine.stop()
            val onlineReturningResolver = object : SyncTrackResolver {
                override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                    ResolvedSyncTrack("https://stream.fallback/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
            }
            val v2GuestWithCustomResolver = RoomSyncEngine(
                transport = bus.guestTransport,
                audioPlayer = guestPlayer,
                trackResolver = onlineReturningResolver,
                clock = guestClock,
                clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
                localPeerId = "guest-v2-custom",
                parentScope = backgroundScope,
                offlineModeProvider = { false },
                networkAvailableProvider = { true },
            )
            v2GuestWithCustomResolver.start(SyncRole.GUEST)
            runCurrent()

            // Guest ignores DjSettingsSync when ROOM_DJ_SETTINGS_SYNC is unsupported
            bus.hostTransport.send(
                SyncMessage.DjSettingsSync(
                    seq = 500L,
                    djSettings = SyncRoomDjSettings(djMix = true),
                ),
            )
            runCurrent()
            assertNull(v2GuestWithCustomResolver.roomDjSettings.value)

            // Guest ignores isTransition crossfade branch when ROOM_DJ_SETTINGS_SYNC is unsupported
            bus.sentToHost.clear()
            v1HostEngine.hostLoadTrack(trackA.copy(trackId = "v1h-track-b"))
            runCurrent()
            val readyB = bus.sentToHost.last { it is SyncMessage.Ready } as SyncMessage.Ready
            assertEquals(TrackReadySource.LOCAL_CACHE, readyB.source)
            assertTrue(guestPlayer.crossfadeCalls.isEmpty())

            v2GuestWithCustomResolver.stop()
            v1HostEngine.stop()
        } finally {
            guestResolver.releaseAll()
            SyncTempCache.clearSession(sessionId)
            OfflineMusicStore.clearAccount(uid)
        }
    }

    @Test
    fun v1GuestWithV2HostForcesTransferPathAndSendsScheduledPlayAfterAttachReady() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 3_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)

        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                if (role == SyncRole.HOST) {
                    ResolvedSyncTrack("https://stream.host/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
                } else {
                    ResolvedSyncTrack("file:///downloaded/${track.trackId}.mp3", TrackReadySource.DOWNLOADED_FROM_HOST)
                }
        }

        val lazyTransferCalls = mutableListOf<String>()
        val v2HostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host-v2",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            ensureHostTrackTransferPath = { trackId ->
                lazyTransferCalls += trackId
                "/sync/track/$trackId?token=v1compat" to 4_096L
            },
        )
        val v1GuestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-v1",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyPreVersioningCapabilities(),
        )

        v2HostEngine.start(SyncRole.HOST)
        v1GuestEngine.start(SyncRole.GUEST)
        runCurrent()

        val hostCompat = v2HostEngine.compatibility.value
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, hostCompat.status)
        assertEquals(1, hostCompat.effectiveVersion)
        assertFalse(v2HostEngine.allDevicesOnline.value)

        // Updating DJ settings stores locally on host, but does NOT send DjSettingsSync over wire
        val dj = SyncRoomDjSettings(djMix = true, crossfade = false)
        v2HostEngine.hostUpdateDjSettings(dj)
        runCurrent()
        assertEquals(dj, v2HostEngine.roomDjSettings.value)
        assertFalse(bus.sentToGuest.any { it is SyncMessage.DjSettingsSync })

        // Host already playing Wave track attaches current track -> v1 guest needs transferPath + autoPlayOnReady=false -> ScheduledPlay after Ready
        hostPlayer.load("https://stream.host/wave-v1.mp3", autoPlay = true)
        hostPlayer.seekTo(15f)
        v2HostEngine.hostAttachCurrentTrack(
            track = SyncTrackMetadata(
                trackId = "wave-v1",
                title = "Wave Song",
                artists = "Artist",
                durationMs = 180_000L,
                fileSizeBytes = 0L,
                audioExtension = "mp3",
                transferPath = null,
            ),
            positionMs = 15_000L,
            isPlaying = true,
        )
        runCurrent()

        val loadSent = bus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().last()
        assertEquals(listOf("wave-v1"), lazyTransferCalls)
        assertEquals("/sync/track/wave-v1?token=v1compat", loadSent.transferPath)
        assertEquals(4_096L, loadSent.fileSizeBytes)
        assertFalse(loadSent.autoPlayOnReady)
        assertFalse(loadSent.isTransition)

        // Advance past ATTACH_PLAY_LEAD_TIME_MS (180ms) so ScheduledPlay fires
        advanceTimeBy(200L)
        runCurrent()

        assertTrue(bus.sentToGuest.any { it is SyncMessage.ScheduledPlay && it.trackId == "wave-v1" })
        assertEquals(SyncSessionPhase.PLAYING, v1GuestEngine.state.value.phase)
        assertEquals(1, guestPlayer.playCalls)

        v2HostEngine.stop()
        v1GuestEngine.stop()
    }

    @Test
    fun mixedV2AndV1GuestsDowngradeAndRestoreOnV1Disconnect() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val g1Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val g2Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)

        val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)
        val guestIncomingByPeer = mapOf(
            "guest-v2" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
            "guest-v1" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
        )
        val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        val guestStates = mapOf(
            "guest-v2" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
            "guest-v1" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
        )
        val connectedPeers = linkedSetOf<String>()

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_BLE
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-v2") g1Clock else g2Clock
                    guestIncomingByPeer[targetPeerId]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                } else {
                    for (peer in connectedPeers) {
                        val c = if (peer == "guest-v2") g1Clock else g2Clock
                        guestIncomingByPeer[peer]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                    }
                }
            }

            override suspend fun stop() {
                connectedPeers.clear()
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        fun guestTransport(peerId: String): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_BLE
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                connectedPeers += peerId
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(IncomingSyncEnvelope(peerId, hostClock.nowMs(), message))
            }

            override suspend fun stop() {
                connectedPeers -= peerId
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }
        }

        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }
        val hostEngine = RoomSyncEngine(
            transport = hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val g1Transport = guestTransport("guest-v2")
        val g2Transport = guestTransport("guest-v1")
        val guestV2Engine = RoomSyncEngine(
            transport = g1Transport,
            audioPlayer = SyncTestAudioPlayer(clock = g1Clock),
            trackResolver = resolver,
            clock = g1Clock,
            clockSynchronizer = NtpClockSynchronizer(g1Transport, g1Clock, interPingDelayMs = 0L),
            localPeerId = "guest-v2",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestV1Engine = RoomSyncEngine(
            transport = g2Transport,
            audioPlayer = SyncTestAudioPlayer(clock = g2Clock),
            trackResolver = resolver,
            clock = g2Clock,
            clockSynchronizer = NtpClockSynchronizer(g2Transport, g2Clock, interPingDelayMs = 0L),
            localPeerId = "guest-v1",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyPreVersioningCapabilities(),
        )

        hostEngine.start(SyncRole.HOST)
        guestV2Engine.start(SyncRole.GUEST)
        runCurrent()

        val djSettings = SyncRoomDjSettings(djMix = true, crossfadeSecs = 6)
        hostEngine.hostUpdateDjSettings(djSettings)
        runCurrent()

        assertEquals(RoomCompatibilityStatus.FULL_MATCH, hostEngine.compatibility.value.status)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, guestV2Engine.compatibility.value.status)
        assertTrue(hostEngine.allDevicesOnline.value)
        assertEquals(djSettings, guestV2Engine.roomDjSettings.value)

        // Pre-versioning legacy guest joins -> both host and modern guest downgrade to compatibility mode
        guestV1Engine.start(SyncRole.GUEST)
        runCurrent()

        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, hostEngine.compatibility.value.status)
        assertEquals(1, hostEngine.compatibility.value.effectiveVersion)
        assertFalse(hostEngine.allDevicesOnline.value)
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, guestV2Engine.compatibility.value.status)
        assertEquals(1, guestV2Engine.compatibility.value.effectiveVersion)
        assertNull(guestV2Engine.roomDjSettings.value)

        // Pre-versioning guest leaves -> host restores FULL_MATCH 1.0, notifies guest, and re-broadcasts DJ settings
        guestV1Engine.stop()
        runCurrent()

        assertEquals(RoomCompatibilityStatus.FULL_MATCH, hostEngine.compatibility.value.status)
        assertEquals(OfflineRoomVersion.CURRENT_VERSION, hostEngine.compatibility.value.effectiveVersion)
        assertTrue(hostEngine.allDevicesOnline.value)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, guestV2Engine.compatibility.value.status)
        assertEquals(OfflineRoomVersion.CURRENT_VERSION, guestV2Engine.compatibility.value.effectiveVersion)
        assertEquals(djSettings, guestV2Engine.roomDjSettings.value)

        hostEngine.stop()
        guestV2Engine.stop()
    }

    @Test
    fun incompatibleHandshakeRejectsGuestWithErrorAndIgnoresMessages() = runTest {
        // Case 1: Strict v2 host (minCompat=2) rejects v1 guest (REMOTE_TOO_OLD)
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val strictV2Host = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host-strict-v2",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 2,
                minCompatibleVersion = 2,
                compatibilityTag = "or2-compat2",
                supportedFeatures = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
            ),
        )
        val v1Guest = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-v1-rejected",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyCapabilities(1),
        )

        val incomingGuestReqs = mutableListOf<IncomingGuestActionRequest>()
        val reqJob = backgroundScope.launch { strictV2Host.incomingGuestRequests.collect { incomingGuestReqs += it } }

        strictV2Host.start(SyncRole.HOST)
        v1Guest.start(SyncRole.GUEST)
        runCurrent()

        val pong = bus.sentToGuest.filterIsInstance<SyncMessage.Pong>().first()
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD.name, pong.incompatibleReason)
        assertFalse(bus.sentToGuest.any { it is SyncMessage.GuestPermissionsSync || it is SyncMessage.QueueSync })
        assertFalse(bus.sentToHost.any { it is SyncMessage.PeerStatus })

        assertEquals(SyncSessionPhase.ERROR, v1Guest.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, v1Guest.compatibility.value.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, v1Guest.compatibility.value.incompatibilityReason)
        val errMsg = assertNotNull(v1Guest.state.value.errorMessage)
        assertFalse(errMsg.any { it.isDigit() }, "User-facing error must not expose version numbers: $errMsg")
        assertIs<TransportConnectionState.Disconnected>(bus.guestState.value)

        // Subsequent non-Ping messages from rejected peer must be ignored by host
        bus.guestTransport.send(
            SyncMessage.GuestActionRequest(
                seq = 99L,
                requestId = "req-ignored",
                requesterPeerId = "guest-v1-rejected",
                requesterName = "Old",
                action = GuestActionKind.PLAY,
            ),
        )
        runCurrent()
        assertTrue(incomingGuestReqs.isEmpty())

        reqJob.cancel()
        strictV2Host.stop()
        v1Guest.stop()

        // Case 2: v2 guest rejected by future strict v3 host (LOCAL_TOO_OLD)
        val bus2 = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val strictV3Host = RoomSyncEngine(
            transport = bus2.hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host-v3",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 3,
                minCompatibleVersion = 3,
                compatibilityTag = "or3-compat3",
                supportedFeatures = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
            ),
        )
        val v2Guest = RoomSyncEngine(
            transport = bus2.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus2.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-v2-rejected",
            parentScope = backgroundScope,
        )

        strictV3Host.start(SyncRole.HOST)
        v2Guest.start(SyncRole.GUEST)
        runCurrent()

        assertEquals(SyncSessionPhase.ERROR, v2Guest.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, v2Guest.compatibility.value.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, v2Guest.compatibility.value.incompatibilityReason)
        assertIs<TransportConnectionState.Disconnected>(bus2.guestState.value)

        strictV3Host.stop()
        v2Guest.stop()
    }

    @Test
    fun hostRejectsJoiningV1PeerWhenExistingPeerRequiresMinCompat2WithoutBreakingSessionOrStallingLoadTrack() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestAClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val guestBClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)

        val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)
        val guestIncomingByPeer = mapOf(
            "guest-a" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
            "guest-b" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
        )
        val sentByPeer = mapOf(
            "guest-a" to mutableListOf<SyncMessage>(),
            "guest-b" to mutableListOf<SyncMessage>(),
        )
        val disconnectPeerCalls = mutableListOf<Pair<String, String>>()
        val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        val guestStates = mapOf(
            "guest-a" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
            "guest-b" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
        )
        val connectedPeers = linkedSetOf<String>()

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-a") guestAClock else guestBClock
                    sentByPeer[targetPeerId]?.add(message)
                    guestIncomingByPeer[targetPeerId]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                } else {
                    for (peer in connectedPeers) {
                        val c = if (peer == "guest-a") guestAClock else guestBClock
                        sentByPeer[peer]?.add(message)
                        guestIncomingByPeer[peer]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                    }
                }
            }

            override suspend fun disconnectPeer(peerId: String, reason: String) {
                disconnectPeerCalls += peerId to reason
                // Intentionally keep peerId in connectedPeers briefly to verify hostLoadTrack does not stall
                // on a not-yet-disconnected rejected peer in incompatiblePeerIds.
            }

            override suspend fun stop() {
                connectedPeers.clear()
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        fun guestTransport(peerId: String): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                connectedPeers += peerId
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(IncomingSyncEnvelope(peerId, hostClock.nowMs(), message))
            }

            override suspend fun stop() {
                connectedPeers -= peerId
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }
        }

        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        val hostEngine = RoomSyncEngine(
            transport = hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host-v3",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 3,
                minCompatibleVersion = 1,
                compatibilityTag = "or3-compat1",
                supportedFeatures = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
            ),
        )
        val gATransport = guestTransport("guest-a")
        val gBTransport = guestTransport("guest-b")
        val guestAEngine = RoomSyncEngine(
            transport = gATransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestAClock),
            trackResolver = resolver,
            clock = guestAClock,
            clockSynchronizer = NtpClockSynchronizer(gATransport, guestAClock, interPingDelayMs = 0L),
            localPeerId = "guest-a",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 3,
                minCompatibleVersion = 2,
                compatibilityTag = "or3-compat2",
                supportedFeatures = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
            ),
        )
        val guestBEngine = RoomSyncEngine(
            transport = gBTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestBClock),
            trackResolver = resolver,
            clock = guestBClock,
            clockSynchronizer = NtpClockSynchronizer(gBTransport, guestBClock, interPingDelayMs = 0L),
            localPeerId = "guest-b",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyCapabilities(1),
        )

        hostEngine.start(SyncRole.HOST)
        guestAEngine.start(SyncRole.GUEST)
        runCurrent()

        assertEquals(RoomCompatibilityStatus.FULL_MATCH, hostEngine.compatibility.value.status)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, guestAEngine.compatibility.value.status)

        // Joining v1 guest-b conflicts with guest-a's minCompatibleVersion=2 -> host rejects guest-b cleanly
        guestBEngine.start(SyncRole.GUEST)
        runCurrent()

        // Existing guest-a session and host room compatibility remain intact
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, hostEngine.compatibility.value.status)
        assertEquals(3, hostEngine.compatibility.value.effectiveVersion)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, guestAEngine.compatibility.value.status)
        assertFalse(sentByPeer["guest-a"]!!.any { it is SyncMessage.RoomCompatibilitySync })

        // Guest-b got rejection Pong + disconnectPeer + ERROR state
        val rejectedPong = sentByPeer["guest-b"]!!.filterIsInstance<SyncMessage.Pong>().first()
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD.name, rejectedPong.incompatibleReason)
        assertTrue(disconnectPeerCalls.any { it.first == "guest-b" })
        assertEquals(SyncSessionPhase.ERROR, guestBEngine.state.value.phase)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, guestBEngine.compatibility.value.status)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, guestBEngine.compatibility.value.incompatibilityReason)

        // Even while guest-b is still in connectedPeers, hostLoadTrack must NOT stall for 10s or broadcast to guest-b
        sentByPeer["guest-a"]!!.clear()
        sentByPeer["guest-b"]!!.clear()
        val loadJob = launch {
            hostEngine.hostLoadTrack(
                track = SyncTrackMetadata("t-mixed", "Mixed", "Art", 120_000L, 1_000L, "mp3"),
                readyTimeoutMs = 10_000L,
            )
        }
        advanceTimeBy(100L)
        runCurrent()

        assertTrue(loadJob.isCompleted, "hostLoadTrack should not stall waiting on rejected peer")
        assertEquals(SyncSessionPhase.READY, hostEngine.state.value.phase)
        assertTrue(sentByPeer["guest-a"]!!.any { it is SyncMessage.LoadTrack && it.trackId == "t-mixed" })
        assertFalse(sentByPeer["guest-b"]!!.any { it is SyncMessage.LoadTrack })

        hostEngine.stop()
        guestAEngine.stop()
        guestBEngine.stop()
    }

    @Test
    fun handleGuestPongInvertsHostPerspectiveIncompatibleReasonAndMapsStandaloneReadySource() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }

        // 1. Host sends Pong(incompatibleReason = "LOCAL_TOO_OLD") -> Guest sees REMOTE_TOO_OLD
        val bus1 = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val guest1 = RoomSyncEngine(
            transport = bus1.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus1.guestTransport, guestClock, pingTimeoutMs = 50L, interPingDelayMs = 0L),
            localPeerId = "guest-inv-1",
            parentScope = backgroundScope,
        )
        guest1.start(SyncRole.GUEST)
        runCurrent()
        val firstPing1 = bus1.sentToHost.filterIsInstance<SyncMessage.Ping>().first()
        bus1.hostTransport.send(
            SyncMessage.Pong(
                protocolVersion = 2,
                seq = firstPing1.seq,
                clientSendMonoMs = firstPing1.clientSendMonoMs,
                hostRecvMonoMs = hostClock.nowMs(),
                hostSendMonoMs = hostClock.nowMs(),
                incompatibleReason = RoomIncompatibilityReason.LOCAL_TOO_OLD.name,
            ),
        )
        runCurrent()
        assertEquals(SyncSessionPhase.ERROR, guest1.state.value.phase)
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, guest1.compatibility.value.incompatibilityReason)
        guest1.stop()

        // 2. Host sends Pong(incompatibleReason = "REMOTE_TOO_OLD") -> Guest sees LOCAL_TOO_OLD
        val bus2 = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val guest2 = RoomSyncEngine(
            transport = bus2.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus2.guestTransport, guestClock, pingTimeoutMs = 50L, interPingDelayMs = 0L),
            localPeerId = "guest-inv-2",
            parentScope = backgroundScope,
        )
        guest2.start(SyncRole.GUEST)
        runCurrent()
        val firstPing2 = bus2.sentToHost.filterIsInstance<SyncMessage.Ping>().first()
        bus2.hostTransport.send(
            SyncMessage.Pong(
                protocolVersion = 2,
                seq = firstPing2.seq,
                clientSendMonoMs = firstPing2.clientSendMonoMs,
                hostRecvMonoMs = hostClock.nowMs(),
                hostSendMonoMs = hostClock.nowMs(),
                incompatibleReason = RoomIncompatibilityReason.REMOTE_TOO_OLD.name,
            ),
        )
        runCurrent()
        assertEquals(SyncSessionPhase.ERROR, guest2.state.value.phase)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, guest2.compatibility.value.incompatibilityReason)
        guest2.stop()

        // 3. Before Pong arrives (STANDALONE), guest maps ONLINE_STREAM -> LOCAL_CACHE on Ready
        val bus3 = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val guest3 = RoomSyncEngine(
            transport = bus3.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus3.guestTransport, guestClock, pingTimeoutMs = 50L, interPingDelayMs = 0L),
            localPeerId = "guest-standalone",
            parentScope = backgroundScope,
        )
        guest3.start(SyncRole.GUEST)
        runCurrent()
        assertEquals(RoomCompatibilityStatus.STANDALONE, guest3.compatibility.value.status)

        bus3.hostTransport.send(
            SyncMessage.LoadTrack(
                protocolVersion = 1,
                seq = 10L,
                commandId = "cmd-pre-pong",
                trackId = "t-pre-pong",
                title = "Pre Pong",
                artists = "Art",
                durationMs = 120_000L,
                fileSizeBytes = 100L,
                audioExtension = "mp3",
                transferPath = "/sync/t-pre-pong",
            ),
        )
        advanceTimeBy(3_500L)
        runCurrent()

        val ready = bus3.sentToHost.filterIsInstance<SyncMessage.Ready>().single()
        assertEquals(TrackReadySource.LOCAL_CACHE, ready.source)
        guest3.stop()
    }

    @Test
    fun hostUpgradeResyncSendsQueueAndPermissionsToRemainingV1Peers() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val g1Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val g2Clock = SchedulerSyncClock(testScheduler, offsetMs = 0L)

        val hostIncoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64)
        val guestIncomingByPeer = mapOf(
            "guest-v1" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
            "guest-restricted" to MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 64),
        )
        val hostState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
        val guestStates = mapOf(
            "guest-v1" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
            "guest-restricted" to MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected),
        )
        val connectedPeers = linkedSetOf<String>()

        val hostTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_BLE
            override val connectionState: StateFlow<TransportConnectionState> = hostState.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = hostIncoming.asSharedFlow()

            override suspend fun start() {
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                if (targetPeerId != null) {
                    val c = if (targetPeerId == "guest-v1") g1Clock else g2Clock
                    guestIncomingByPeer[targetPeerId]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                } else {
                    for (peer in connectedPeers) {
                        val c = if (peer == "guest-v1") g1Clock else g2Clock
                        guestIncomingByPeer[peer]?.emit(IncomingSyncEnvelope("host", c.nowMs(), message))
                    }
                }
            }

            override suspend fun stop() {
                connectedPeers.clear()
                hostState.value = TransportConnectionState.Disconnected
            }
        }

        fun guestTransport(peerId: String): RoomTransport = object : RoomTransport {
            override val kind: TransportKind = TransportKind.LOCAL_BLE
            override val connectionState: StateFlow<TransportConnectionState> = guestStates[peerId]!!.asStateFlow()
            override val incoming: Flow<IncomingSyncEnvelope> = guestIncomingByPeer[peerId]!!.asSharedFlow()

            override suspend fun start() {
                connectedPeers += peerId
                guestStates[peerId]!!.value = TransportConnectionState.Connected(peerCount = 1, transportKind = kind)
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }

            override suspend fun send(message: SyncMessage, targetPeerId: String?) {
                hostIncoming.emit(IncomingSyncEnvelope(peerId, hostClock.nowMs(), message))
            }

            override suspend fun stop() {
                connectedPeers -= peerId
                guestStates[peerId]!!.value = TransportConnectionState.Disconnected
                hostState.value = TransportConnectionState.Connected(
                    peerCount = connectedPeers.size,
                    transportKind = kind,
                    connectedPeerIds = connectedPeers.toSet(),
                )
            }
        }

        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }
        val hostEngine = RoomSyncEngine(
            transport = hostTransport,
            audioPlayer = SyncTestAudioPlayer(clock = hostClock),
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
        )
        val g1Transport = guestTransport("guest-v1")
        val g2Transport = guestTransport("guest-restricted")
        val guestV1Engine = RoomSyncEngine(
            transport = g1Transport,
            audioPlayer = SyncTestAudioPlayer(clock = g1Clock),
            trackResolver = resolver,
            clock = g1Clock,
            clockSynchronizer = NtpClockSynchronizer(g1Transport, g1Clock, interPingDelayMs = 0L),
            localPeerId = "guest-v1",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomVersion.legacyCapabilities(1),
        )
        val guestRestrictedEngine = RoomSyncEngine(
            transport = g2Transport,
            audioPlayer = SyncTestAudioPlayer(clock = g2Clock),
            trackResolver = resolver,
            clock = g2Clock,
            clockSynchronizer = NtpClockSynchronizer(g2Transport, g2Clock, interPingDelayMs = 0L),
            localPeerId = "guest-restricted",
            parentScope = backgroundScope,
            localCapabilities = OfflineRoomCapabilities(
                roomVersion = 1,
                minCompatibleVersion = 1,
                compatibilityTag = "or1-compat1",
                supportedFeatures = setOf(OfflineRoomFeature.CORE_PLAYBACK),
            ),
        )

        hostEngine.start(SyncRole.HOST)
        guestRestrictedEngine.start(SyncRole.GUEST)
        guestV1Engine.start(SyncRole.GUEST)
        runCurrent()

        assertFalse(hostEngine.compatibility.value.supports(OfflineRoomFeature.QUEUE_SYNC))
        assertFalse(hostEngine.compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS))

        val queue = RoomQueueState(
            currentTrack = SyncTrackMetadata("q-1", "Queued", "Artist", 180_000L, 1_000L, "mp3"),
        )
        val perms = GuestPlaybackPermissions(
            pausePlay = GuestPermissionMode.ALLOW,
            seek = GuestPermissionMode.ALLOW,
            skip = GuestPermissionMode.DENY,
            queue = GuestPermissionMode.ALLOW,
        )
        hostEngine.hostUpdateQueueState(queue)
        hostEngine.hostUpdateGuestPermissions(perms)
        runCurrent()

        // Neither queue nor permissions were synced while restricted peer was in the room
        assertNull(guestV1Engine.queueState.value.currentTrack)
        assertEquals(GuestPlaybackPermissions(), guestV1Engine.guestPermissions.value)

        // Restricted peer disconnects -> remaining v1 peer re-enables QUEUE_SYNC and GUEST_ACTIONS
        guestRestrictedEngine.stop()
        runCurrent()

        assertTrue(hostEngine.compatibility.value.supports(OfflineRoomFeature.QUEUE_SYNC))
        assertTrue(hostEngine.compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS))
        assertEquals(queue, guestV1Engine.queueState.value)
        assertEquals(perms, guestV1Engine.guestPermissions.value)

        hostEngine.stop()
        guestV1Engine.stop()
    }

    @Test
    fun rawPreVersioningPingAndPongWithoutMetadataResolveToLegacyFeatures() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
        }

        // 1) Host 1.0 receives raw unversioned v1 Ping (minCompatibleVersion=null, compatibilityTag=null, supportedFeatures=null)
        val hostBus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val hostEngine = RoomSyncEngine(
            transport = hostBus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host-v1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
            ensureHostTrackTransferPath = { trackId -> "/sync/$trackId.mp3" to 2_048L },
        )
        hostEngine.start(SyncRole.HOST)
        hostBus.guestTransport.start()
        hostBus.guestTransport.send(
            SyncMessage.Ping(
                protocolVersion = 1,
                seq = 1L,
                clientSendMonoMs = guestClock.nowMs(),
                minCompatibleVersion = null,
                compatibilityTag = null,
                supportedFeatures = null,
            ),
        )
        runCurrent()

        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, hostEngine.compatibility.value.status)
        assertFalse(hostEngine.compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertFalse(hostEngine.compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
        assertTrue(hostEngine.compatibility.value.supports(OfflineRoomFeature.CORE_PLAYBACK))

        // Attaching playing track forces transferPath + autoPlayOnReady=false and sends ScheduledPlay after Ready
        hostPlayer.load("https://stream.host/raw.mp3", autoPlay = true)
        hostEngine.hostAttachCurrentTrack(
            track = SyncTrackMetadata("raw-1", "Raw", "Art", 120_000L, 0L, "mp3"),
            positionMs = 5_000L,
            isPlaying = true,
        )
        runCurrent()
        val loadMsg = hostBus.sentToGuest.filterIsInstance<SyncMessage.LoadTrack>().last()
        assertEquals("/sync/raw-1.mp3", loadMsg.transferPath)
        assertFalse(loadMsg.autoPlayOnReady)

        hostBus.guestTransport.send(
            SyncMessage.Ready(
                protocolVersion = 1,
                seq = 2L,
                commandId = loadMsg.commandId,
                peerId = "guest-raw",
                trackId = "raw-1",
                source = TrackReadySource.DOWNLOADED_FROM_HOST,
                bufferedPositionMs = 5_000L,
            ),
        )
        runCurrent()
        assertTrue(hostBus.sentToGuest.any { it is SyncMessage.ScheduledPlay && it.trackId == "raw-1" })
        hostEngine.stop()

        // 2) Guest 1.0 receives raw unversioned v1 Pong (no metadata fields)
        val guestBus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val guestEngine = RoomSyncEngine(
            transport = guestBus.guestTransport,
            audioPlayer = SyncTestAudioPlayer(clock = guestClock),
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(guestBus.guestTransport, guestClock, pingTimeoutMs = 50L, interPingDelayMs = 0L),
            localPeerId = "guest-v1",
            parentScope = backgroundScope,
        )
        guestEngine.start(SyncRole.GUEST)
        runCurrent()
        val ping = guestBus.sentToHost.filterIsInstance<SyncMessage.Ping>().first()
        guestBus.hostTransport.send(
            SyncMessage.Pong(
                protocolVersion = 1,
                seq = ping.seq,
                clientSendMonoMs = ping.clientSendMonoMs,
                hostRecvMonoMs = hostClock.nowMs(),
                hostSendMonoMs = hostClock.nowMs(),
                minCompatibleVersion = null,
                compatibilityTag = null,
                supportedFeatures = null,
            ),
        )
        runCurrent()

        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, guestEngine.compatibility.value.status)
        assertFalse(guestEngine.compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertFalse(guestEngine.compatibility.value.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
        assertTrue(guestEngine.compatibility.value.supports(OfflineRoomFeature.CORE_PLAYBACK))
        guestEngine.stop()
    }

    @Test
    fun staleHeartbeatAfterHostSeekIsIgnoredByGuest() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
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
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val track = SyncTrackMetadata("stale-1", "Stale Test", "Art", 200_000L, 100L, "mp3")
        hostEngine.hostLoadTrack(track)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        hostEngine.hostSeek(targetPositionMs = 60_000L, leadTimeMs = 150L, resumeAfterSeek = true)
        runCurrent()
        val seekMsg = bus.sentToGuest.filterIsInstance<SyncMessage.Seek>().last()
        val seeksCountAfterHostSeek = guestPlayer.seeksMs.size

        // Advance past the 1500ms post-seek grace window so only stale seq/hostMonoMs guards protect guest
        advanceTimeBy(1_600L)
        runCurrent()

        // 1. Stale Heartbeat with seq <= Seek.seq and backward position=1000ms must be ignored
        bus.hostTransport.send(
            SyncMessage.Heartbeat(
                seq = seekMsg.seq,
                hostMonoMs = seekMsg.targetHostMonoMs + 2_000L,
                trackId = "stale-1",
                positionMs = 1_000L,
                isPlaying = true,
            ),
        )
        runCurrent()

        // 2. Stale Heartbeat with higher seq but hostMonoMs < Seek.targetHostMonoMs must also be ignored
        bus.hostTransport.send(
            SyncMessage.Heartbeat(
                seq = seekMsg.seq + 500L,
                hostMonoMs = seekMsg.targetHostMonoMs - 50L,
                trackId = "stale-1",
                positionMs = 1_000L,
                isPlaying = true,
            ),
        )
        runCurrent()

        assertEquals(seeksCountAfterHostSeek, guestPlayer.seeksMs.size)
        assertTrue(guestPlayer.exactPositionMs() >= 60_000L)
        assertEquals(DriftCorrectionAction.None, guestEngine.state.value.lastCorrectionAction)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun heartbeatsDuringControlSettleGraceWindowAreIgnored() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val track1 = SyncTrackMetadata("grace-1", "Grace 1", "Art", 200_000L, 0L, "mp3")
        hostEngine.hostLoadTrack(track1)
        runCurrent()

        // 1. Post-ScheduledPlay grace window ignores even gross >=1200ms drift
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()
        val seeksAfterPlay = guestPlayer.seeksMs.size
        val ratesAfterPlay = guestPlayer.rateChanges.size
        guestPlayer.injectDriftMs(-1_500L)
        advanceTimeBy(1_100L)
        runCurrent()
        assertEquals(seeksAfterPlay, guestPlayer.seeksMs.size)
        assertEquals(ratesAfterPlay, guestPlayer.rateChanges.size)
        assertEquals(DriftCorrectionAction.None, guestEngine.state.value.lastCorrectionAction)

        // 2. Post-Seek grace window ignores gross drift
        hostEngine.hostSeek(targetPositionMs = 30_000L, leadTimeMs = 150L, resumeAfterSeek = true)
        runCurrent()
        val seeksAfterSeek = guestPlayer.seeksMs.size
        val ratesAfterSeek = guestPlayer.rateChanges.size
        guestPlayer.injectDriftMs(-1_500L)
        advanceTimeBy(1_100L)
        runCurrent()
        assertEquals(seeksAfterSeek, guestPlayer.seeksMs.size)
        assertEquals(ratesAfterSeek, guestPlayer.rateChanges.size)
        assertEquals(DriftCorrectionAction.None, guestEngine.state.value.lastCorrectionAction)

        // 3. Post-autoPlayOnReady grace window ignores gross drift
        val track2 = SyncTrackMetadata("grace-2", "Grace 2", "Art", 200_000L, 0L, "mp3")
        hostEngine.hostAttachCurrentTrack(track2, positionMs = 10_000L, isPlaying = true)
        runCurrent()
        val seeksAfterAttach = guestPlayer.seeksMs.size
        val ratesAfterAttach = guestPlayer.rateChanges.size
        guestPlayer.injectDriftMs(-1_500L)
        advanceTimeBy(1_100L)
        runCurrent()
        assertEquals(seeksAfterAttach, guestPlayer.seeksMs.size)
        assertEquals(ratesAfterAttach, guestPlayer.rateChanges.size)
        assertEquals(DriftCorrectionAction.None, guestEngine.state.value.lastCorrectionAction)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun hostSeekPausesDuringLeadWindowBeforePlayingSynchronously() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 5_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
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
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val track = SyncTrackMetadata("seek-lead", "Seek Lead", "Art", 200_000L, 100L, "mp3")
        hostEngine.hostLoadTrack(track)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        hostPlayer.playbackEvents.clear()
        hostPlayer.seeksMs.clear()
        guestPlayer.playbackEvents.clear()
        hostPlayer.playTimestampMs = null
        guestPlayer.playTimestampMs = null

        val seekJob = launch {
            hostEngine.hostSeek(targetPositionMs = 45_000L, leadTimeMs = 150L, resumeAfterSeek = true)
        }
        advanceTimeBy(75L)
        runCurrent()

        // Mid-lead window: host and guest must BOTH be paused at 45s (host must not play ahead by 150ms)
        assertEquals(PlaybackStatus.Paused, hostPlayer.state.value.status)
        assertEquals(PlaybackStatus.Paused, guestPlayer.state.value.status)
        assertEquals(45_000L, hostPlayer.exactPositionMs())
        assertEquals(45_000L, guestPlayer.exactPositionMs())

        advanceTimeBy(75L)
        runCurrent()
        seekJob.join()

        assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)
        assertEquals(PlaybackStatus.Playing, guestPlayer.state.value.status)
        assertEquals(1, hostPlayer.seeksMs.size)
        assertEquals(listOf("pause", "seekTo(45000)", "play"), hostPlayer.playbackEvents)
        assertEquals(hostPlayer.playTimestampMs!! - 5_000L, guestPlayer.playTimestampMs)

        // resumeAfterSeek = false must pause BEFORE seeking and perform only 1 seek
        hostPlayer.playbackEvents.clear()
        hostPlayer.seeksMs.clear()
        hostEngine.hostSeek(targetPositionMs = 60_000L, leadTimeMs = 150L, resumeAfterSeek = false)
        runCurrent()
        assertEquals(PlaybackStatus.Paused, hostPlayer.state.value.status)
        assertEquals(PlaybackStatus.Paused, guestPlayer.state.value.status)
        assertEquals(1, hostPlayer.seeksMs.size)
        assertEquals(listOf("pause", "seekTo(60000)"), hostPlayer.playbackEvents)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun guestLoadTrackTransitionAndScheduleTransitionEmitSyncGuestTransitionEvent() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 3_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(supportsSyncDualDeck = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsSyncDualDeck = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        hostEngine.hostUpdateDjSettings(SyncRoomDjSettings(djMix = true, crossfade = false, crossfadeSecs = 5))
        runCurrent()

        val trackA = SyncTrackMetadata("tr-a", "Track A", "Art", 180_000L, 0L, "mp3")
        val trackB = SyncTrackMetadata("tr-b", "Track B", "Art", 180_000L, 0L, "mp3")
        val trackC = SyncTrackMetadata("tr-c", "Track C", "Art", 180_000L, 0L, "mp3")

        hostEngine.hostLoadTrack(trackA)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        // 1. LoadTrack(isTransition = true) emits SyncGuestTransitionEvent
        hostEngine.hostNotifyLocalTransition(
            track = trackB,
            startPositionMs = 4_000L,
            transitionDurationMs = 5_000L,
            djMode = true,
            isPlaying = true,
        )
        runCurrent()

        assertTrue(guestEngine.state.value.isTransitionActive)
        val localTransEvent = assertNotNull(guestEngine.state.value.activeTransitionEvent)
        assertEquals("tr-a", localTransEvent.fromTrackId)
        assertEquals("tr-b", localTransEvent.toTrackId)
        assertEquals(5_000L, localTransEvent.durationMs)
        assertTrue(localTransEvent.isDjMode)

        advanceTimeBy(5_000L)
        runCurrent()
        assertFalse(guestEngine.state.value.isTransitionActive)

        // 2. ScheduleTransition emits a new SyncGuestTransitionEvent when Deck B transition starts
        hostEngine.hostUpdateQueueState(
            RoomQueueState(
                currentTrack = trackB,
                upcomingTracks = listOf(trackC),
                transitionMode = SyncTransitionMode.DJ_MIX,
                crossfadeDurationMs = 2_000L,
            ),
        )
        hostEngine.hostPreloadNextTrack(
            nextTrack = trackC,
            transitionMode = SyncTransitionMode.DJ_MIX,
            crossfadeDurationMs = 2_000L,
            cueInMs = 1_000L,
        )
        runCurrent()

        hostEngine.hostScheduleTransition(
            SyncTransitionParams(
                fromTrackId = "tr-b",
                toTrackId = "tr-c",
                transitionStartHostMonoMs = hostClock.nowMs() + 200L,
                durationMs = 2_000L,
                deckBCueInMs = 1_000L,
            ),
        )
        runCurrent()
        // Before Deck B starts (still waiting 200ms), activeTransitionEvent has not updated to tr-c yet
        assertEquals(localTransEvent.eventId, guestEngine.state.value.activeTransitionEvent?.eventId)

        advanceTimeBy(250L)
        runCurrent()
        val schedTransEvent = assertNotNull(guestEngine.state.value.activeTransitionEvent)
        assertTrue(schedTransEvent.eventId > localTransEvent.eventId)
        assertEquals("tr-b", schedTransEvent.fromTrackId)
        assertEquals("tr-c", schedTransEvent.toTrackId)
        assertEquals(2_000L, schedTransEvent.durationMs)
        assertTrue(schedTransEvent.isDjMode)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun pingDuringActiveLoadBarrierOrScheduledPlayDoesNotSendDuplicateCatchupOrPause() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 2_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(clock = guestClock)
        val guestResolveGate = CompletableDeferred<Unit>()
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack {
                if (role == SyncRole.GUEST && track.trackId == "barrier-1") {
                    guestResolveGate.await()
                }
                return ResolvedSyncTrack("file:///cache/${track.trackId}.mp3", TrackReadySource.LOCAL_CACHE)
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
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val track = SyncTrackMetadata("barrier-1", "Barrier Track", "Art", 180_000L, 100L, "mp3")
        val loadJob = launch { hostEngine.hostLoadTrack(track) }
        runCurrent()

        // Host has broadcast LoadTrack and is waiting on the ready barrier while guest resolves track
        assertEquals(1, bus.sentToGuest.count { it is SyncMessage.LoadTrack })
        assertTrue(bus.sentToGuest.none { it is SyncMessage.Pause })

        // Periodic/burst Ping during the active load barrier must NOT trigger duplicate catchup LoadTrack
        bus.guestTransport.send(SyncMessage.Ping(seq = 900L, clientSendMonoMs = guestClock.nowMs()))
        runCurrent()
        assertEquals(1, bus.sentToGuest.count { it is SyncMessage.LoadTrack })
        assertTrue(bus.sentToGuest.none { it is SyncMessage.Pause })

        guestResolveGate.complete(Unit)
        runCurrent()
        loadJob.join()

        // During scheduledPlayJob lead window, Ping must not send catchup LoadTrack or Pause
        val playJob = launch { hostEngine.hostPlay(leadTimeMs = 200L) }
        advanceTimeBy(50L)
        runCurrent()
        bus.guestTransport.send(SyncMessage.Ping(seq = 901L, clientSendMonoMs = guestClock.nowMs()))
        runCurrent()
        assertEquals(1, bus.sentToGuest.count { it is SyncMessage.LoadTrack })
        assertTrue(bus.sentToGuest.none { it is SyncMessage.Pause })

        advanceTimeBy(200L)
        runCurrent()
        playJob.join()

        assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)
        assertEquals(PlaybackStatus.Playing, guestPlayer.state.value.status)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun guestPauseAndSeekClearActiveLocalTransitionState() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 3_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(supportsSyncDualDeck = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsSyncDualDeck = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack =
                ResolvedSyncTrack("https://stream.test/${track.trackId}.mp3", TrackReadySource.ONLINE_STREAM)
        }

        val hostEngine = RoomSyncEngine(
            transport = bus.hostTransport,
            audioPlayer = hostPlayer,
            trackResolver = resolver,
            clock = hostClock,
            localPeerId = "host",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )
        val guestEngine = RoomSyncEngine(
            transport = bus.guestTransport,
            audioPlayer = guestPlayer,
            trackResolver = resolver,
            clock = guestClock,
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
            offlineModeProvider = { false },
            networkAvailableProvider = { true },
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()
        hostEngine.hostUpdateDjSettings(SyncRoomDjSettings(djMix = true, crossfade = false, crossfadeSecs = 5))
        runCurrent()

        val trackA = SyncTrackMetadata("tr-a", "Track A", "Art", 180_000L, 0L, "mp3")
        val trackB = SyncTrackMetadata("tr-b", "Track B", "Art", 180_000L, 0L, "mp3")
        val trackC = SyncTrackMetadata("tr-c", "Track C", "Art", 180_000L, 0L, "mp3")

        hostEngine.hostLoadTrack(trackA)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        // 1. Pause clears active local transition state on guest
        hostEngine.hostNotifyLocalTransition(
            track = trackB,
            startPositionMs = 0L,
            transitionDurationMs = 5_000L,
            djMode = true,
            isPlaying = true,
        )
        runCurrent()
        assertTrue(guestEngine.state.value.isTransitionActive)
        assertNotNull(guestEngine.state.value.activeTransitionEvent)

        hostEngine.hostPause()
        runCurrent()
        assertFalse(guestEngine.state.value.isTransitionActive)
        assertNull(guestEngine.state.value.activeTransitionEvent)

        // 2. Resume playback, start a new local transition, then Seek clears active local transition state on guest
        hostEngine.hostPlay(leadTimeMs = 100L)
        advanceTimeBy(100L)
        runCurrent()
        hostEngine.hostNotifyLocalTransition(
            track = trackC,
            startPositionMs = 0L,
            transitionDurationMs = 5_000L,
            djMode = true,
            isPlaying = true,
        )
        runCurrent()
        assertTrue(guestEngine.state.value.isTransitionActive)
        assertNotNull(guestEngine.state.value.activeTransitionEvent)

        val seekJob = launch {
            hostEngine.hostSeek(targetPositionMs = 20_000L, leadTimeMs = 100L, resumeAfterSeek = true)
        }
        advanceTimeBy(50L)
        runCurrent()
        assertFalse(guestEngine.state.value.isTransitionActive)
        assertNull(guestEngine.state.value.activeTransitionEvent)

        advanceTimeBy(60L)
        runCurrent()
        seekJob.join()
        assertFalse(guestEngine.state.value.isTransitionActive)
        assertNull(guestEngine.state.value.activeTransitionEvent)

        hostEngine.stop()
        guestEngine.stop()
    }

    @Test
    fun stoppingGuestEngineStopsGuestAudioWhileStoppingHostEngineKeepsHostPlaying() = runTest {
        val hostClock = SchedulerSyncClock(testScheduler, offsetMs = 1_000L)
        val guestClock = SchedulerSyncClock(testScheduler, offsetMs = 0L)
        val bus = InMemoryRoomBus(hostClock = hostClock, guestClock = guestClock)
        val hostPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = hostClock)
        val guestPlayer = SyncTestAudioPlayer(supportsPlaybackRateControl = true, clock = guestClock)
        val resolver = object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole) = ResolvedSyncTrack(
                localUrlOrPath = "file:///cache/${track.trackId}.mp3",
                source = TrackReadySource.LOCAL_CACHE,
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
            clockSynchronizer = NtpClockSynchronizer(bus.guestTransport, guestClock, interPingDelayMs = 0L),
            localPeerId = "guest-1",
            parentScope = backgroundScope,
        )

        hostEngine.start(SyncRole.HOST)
        guestEngine.start(SyncRole.GUEST)
        runCurrent()

        val track = SyncTrackMetadata("tr-stop", "Stop Track", "Artist", 180_000L, 0L, "mp3")
        hostEngine.hostLoadTrack(track)
        runCurrent()
        hostEngine.hostPlay(leadTimeMs = 100L)
        runCurrent()

        assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)
        assertEquals(PlaybackStatus.Playing, guestPlayer.state.value.status)

        guestEngine.stop()
        assertEquals(PlaybackStatus.Idle, guestPlayer.state.value.status)
        assertTrue(guestPlayer.stopCalls >= 1)

        val hostStopsBefore = hostPlayer.stopCalls
        hostEngine.stop()
        assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)
        assertEquals(hostStopsBefore, hostPlayer.stopCalls)
    }
}
