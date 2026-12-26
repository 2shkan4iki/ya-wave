package com.yawave.app.network.ynison

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.RepeatMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class YnisonSessionEngineTest {

    private class FakeSocketConnection(
        private val failOnSendPredicate: (YnisonV2Request) -> Boolean = { false },
    ) : YnisonSocketConnection {
        private val _events = Channel<YnisonV2Event>(Channel.UNLIMITED)
        override val events: ReceiveChannel<YnisonV2Event> = _events

        val sentRequests = mutableListOf<YnisonV2Request>()
        var closedReason: String? = null

        suspend fun emit(event: YnisonV2Event) {
            _events.send(event)
        }

        fun closeIncoming() {
            _events.close()
        }

        override suspend fun send(request: YnisonV2Request) {
            if (failOnSendPredicate(request)) {
                throw IllegalStateException("Simulated send failure")
            }
            sentRequests.add(request)
        }

        override suspend fun close(reason: String) {
            closedReason = reason
            _events.close()
        }
    }

    private class FakeConnector(
        private val socketFactory: (Int, YnisonDeviceProfile) -> FakeSocketConnection = { _, _ -> FakeSocketConnection() },
    ) : YnisonSocketConnector {
        val sockets = mutableListOf<FakeSocketConnection>()
        val profiles = mutableListOf<YnisonDeviceProfile>()

        override suspend fun connect(token: String, profile: YnisonDeviceProfile): ConnectedYnisonSocket {
            val socket = socketFactory(sockets.size, profile)
            sockets.add(socket)
            profiles.add(profile)
            return ConnectedYnisonSocket(
                connection = socket,
                redirect = YnisonRedirectResponse(
                    host = "ynison.test",
                    redirectTicket = "ticket-${sockets.size}",
                    sessionId = sockets.size.toLong(),
                ),
            )
        }
    }

    private class RecordingBridge : YnisonLocalPlayerBridge {
        val calls = mutableListOf<String>()
        var lastHandover: Triple<AdoptedRemoteQueue, Long, Boolean>? = null
        var lastHandoverDurationMs: Long? = null
        var lastHandoverSpeed: Double? = null
        var lastAddedTracks: Triple<List<YnisonTrackRef>, Int?, YnisonTrackSource>? = null
        var lastStartSource: Pair<YnisonPlaybackStartRequest, YnisonAnalyticsContext>? = null

        override suspend fun onAdoptHandoverQueue(
            adopted: AdoptedRemoteQueue,
            positionMs: Long,
            durationMs: Long,
            paused: Boolean,
            speed: Double,
        ) {
            lastHandover = Triple(adopted, positionMs, paused)
            lastHandoverDurationMs = durationMs
            lastHandoverSpeed = speed
            calls.add("adopt:${adopted.currentIndex}:$positionMs:$paused")
        }

        override suspend fun onRemotePlay() { calls.add("play") }
        override suspend fun onRemotePause() { calls.add("pause") }
        override suspend fun onLostActivityStopLocal() { calls.add("stopLocal") }
        override suspend fun onRemoteSeek(positionMs: Long) { calls.add("seek:$positionMs") }
        override suspend fun onRemoteSetVolume(volume: Double) { calls.add("volume:$volume") }
        override suspend fun onRemoteSetSpeed(speed: Double) { calls.add("speed:$speed") }
        override suspend fun onRemoteSetRepeat(repeatMode: RepeatMode) { calls.add("repeat:$repeatMode") }
        override suspend fun onRemoteSetShuffle(enabled: Boolean) { calls.add("shuffle:$enabled") }
        override suspend fun onRemoteNext() { calls.add("next") }
        override suspend fun onRemotePrev(force: Boolean) { calls.add("prev:$force") }
        override suspend fun onRemotePlayItem(fullIndex: Int) { calls.add("playItem:$fullIndex") }

        override suspend fun onRemoteAddTracks(
            tracks: List<YnisonTrackRef>,
            insertIndex: Int?,
            source: YnisonTrackSource,
        ) {
            lastAddedTracks = Triple(tracks, insertIndex, source)
            calls.add("addTracks:${tracks.size}:$insertIndex")
        }

        override suspend fun onRemoteMoveInQueue(fromFullIndex: Int, toFullIndex: Int) {
            calls.add("move:$fromFullIndex->$toFullIndex")
        }

        override suspend fun onRemoteRemoveFromQueue(fullIndices: List<Int>) {
            calls.add("remove:${fullIndices.joinToString(",")}")
        }

        override suspend fun onRemoteStartSource(
            request: YnisonPlaybackStartRequest,
            analytics: YnisonAnalyticsContext,
        ) {
            lastStartSource = request to analytics
            calls.add("startSource:${request::class.simpleName}")
        }
    }

    private fun profile(
        deviceId: String = "dev-me",
        connectionType: YnisonConnectionType = YnisonConnectionType.STANDARD,
    ) = YnisonDeviceProfile(
        deviceId = deviceId,
        title = "YaWave Test",
        type = YnisonDeviceType.WEB_DESKTOP,
        connectionType = connectionType,
    )

    private fun device(deviceId: String, volume: Double = 0.8) = YnisonDevice(
        info = YnisonDeviceInfo(deviceId, "Device $deviceId", YnisonDeviceType.ANDROID, "YM", "1.0"),
        capabilities = YnisonDeviceCapabilities(true, true, true),
        volume = volume,
    )

    private fun remoteWaveState(
        trackIds: List<String> = listOf("r1", "r2", "r3"),
        currentIndex: Int = 1,
        progressMs: Long = 10_000L,
        durationMs: Long = 200_000L,
        paused: Boolean = false,
        speed: Double = 1.0,
    ) = YnisonPlayerState(
        playingStatus = YnisonPlayingStatus(progressMs, durationMs, paused, speed),
        queue = YnisonQueue.WaveQueue(
            currentPlayableIndex = currentIndex,
            livePlayableIndex = trackIds.size,
            playableList = trackIds.map { YnisonTrackPlayable(YnisonTrackRef(it, "alb-$it")) },
            trackSources = listOf(
                YnisonTrackSourceEntry(
                    key = 0,
                    source = YnisonTrackSource.PhonotekaSource(YnisonPhonotekaEntity.Album("555")),
                ),
            ),
        ),
        fallbackMeta = YnisonFallbackMeta("Remote Track"),
    )

    private fun localSnapshot(
        count: Int = 3,
        index: Int = 0,
        isPlaying: Boolean = true,
        positionMs: Long = 5_000L,
    ) = LocalPlaybackSnapshot(
        queue = (0 until count).map { i -> Track(id = "loc-$i", albumId = "alb-$i", title = "Local $i", durationMs = 180_000L) },
        index = index,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = 180_000L,
        sourceTarget = "album:100",
    )

    @Test
    fun passiveConnectMirrorsRemoteStateAndPrivateGroupStartsActive() = runTest {
        var now = 10_000L
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
        )

        engine.start(
            tokenProvider = { "tok-1" },
            profileProvider = { profile("dev-me", YnisonConnectionType.STANDARD) },
            initialLocalProvider = { null },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        assertIs<YnisonV2Request.Connect>(socket.sentRequests.single())

        val remote = remoteWaveState(progressMs = 15_000L, paused = false)
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remote, YnisonStateVersion("rev-remote-1", now)),
                    devices = listOf(device("dev-me"), device("dev-other")),
                    activeDeviceId = "dev-other",
                ),
            ),
        )
        runCurrent()

        assertEquals(YnisonConnectionState.Connected, engine.snapshot.value.connectionState)
        assertFalse(engine.snapshot.value.isActive)
        assertEquals("dev-other", engine.snapshot.value.activeDeviceId)
        assertEquals(15_000L, engine.snapshot.value.remoteState?.playingStatus?.progressMs)

        // Forwarded status update updates remote mirror
        now += 1_000L
        socket.emit(
            YnisonV2Event.ForwardedPlayerStateCommand(
                rid = "r2",
                version = YnisonStateVersion("rev-remote-2", now),
                command = YnisonPlayerStateUpdateKind.UpdatePlayingStatus(
                    YnisonPlayingStatus(25_000L, 200_000L, paused = true),
                ),
            ),
        )
        runCurrent()
        assertEquals(25_000L, engine.snapshot.value.remoteState?.playingStatus?.progressMs)
        assertTrue(engine.snapshot.value.remoteState?.playingStatus?.paused == true)

        engine.stop()
        runCurrent()

        // PRIVATE_GROUP starts active even when activeDeviceId is null
        val pgConnector = FakeConnector()
        val pgEngine = YnisonSessionEngine(
            connector = pgConnector,
            bridge = RecordingBridge(),
            scope = backgroundScope,
            clockMs = { now },
        )
        pgEngine.start(
            tokenProvider = { "tok-1" },
            profileProvider = { profile("dev-pg", YnisonConnectionType.PRIVATE_GROUP) },
            initialLocalProvider = { localSnapshot() },
            initialVolumeProvider = { 1.0 },
        )
        runCurrent()

        val pgSocket = pgConnector.sockets.single()
        val pgConnect = assertIs<YnisonV2Request.Connect>(pgSocket.sentRequests.single())
        assertTrue(pgConnect.isCurrentlyActive)
        pgSocket.emit(
            YnisonV2Event.FullState(
                rid = "r-pg",
                fullState = YnisonFullState(
                    playerState = pgConnect.playerStateSnapshot,
                    devices = listOf(device("dev-pg")),
                    activeDeviceId = null,
                ),
            ),
        )
        runCurrent()
        assertTrue(pgEngine.snapshot.value.isActive)
        pgEngine.stop()
    }

    @Test
    fun handoverToDeviceAdoptsQueueWithExtrapolatedProgressAndLosingActivityStopsLocalWithoutEcho() = runTest {
        var now = 20_000L
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
        )

        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { null },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        // Initially passive
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remoteWaveState(), YnisonStateVersion("rev-1", now)),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-phone",
                ),
            ),
        )
        runCurrent()
        assertFalse(engine.snapshot.value.isActive)

        // Remote transfers playback TO us 3 seconds after actionTimestamp (at 1.5x speed -> +4500ms)
        val actionTs = now
        now += 3_000L
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r2",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(
                        remoteWaveState(progressMs = 10_000L, paused = false, speed = 1.5),
                        YnisonStateVersion("rev-handover", actionTs),
                    ),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-me",
                ),
                isHandover = true,
            ),
        )
        runCurrent()

        assertTrue(engine.snapshot.value.isActive)
        assertEquals(14_500L, bridge.lastHandover?.second)
        assertEquals(false, bridge.lastHandover?.third)
        assertEquals(1.5, bridge.lastHandoverSpeed)

        // Now another device takes activity away -> stopLocal called, NO Pause echoed back!
        val sentBeforeLoss = socket.sentRequests.size
        now += 1_000L
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r3",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(
                        remoteWaveState(progressMs = 16_000L, paused = false),
                        YnisonStateVersion("rev-lost", now),
                    ),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-phone",
                ),
            ),
        )
        runCurrent()

        assertFalse(engine.snapshot.value.isActive)
        assertTrue("stopLocal" in bridge.calls)
        assertEquals(sentBeforeLoss, socket.sentRequests.size)
        engine.stop()
    }

    @Test
    fun localTakeoverGoalDoesNotClobberLocalQueueAndPublishesUpdateState() = runTest {
        var now = 30_000L
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
        )

        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { null },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remoteWaveState(), YnisonStateVersion("rev-r1", now)),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-phone",
                ),
            ),
        )
        runCurrent()

        // Request local takeover with our own local snapshot
        val myLocal = localSnapshot(count = 4, index = 2, isPlaying = true, positionMs = 22_000L)
        engine.requestLocalTakeover(myLocal)
        runCurrent()

        val activeReq = assertIs<YnisonV2Request.ActiveDevice>(socket.sentRequests.last())
        assertEquals("dev-me", activeReq.deviceId)

        // Server confirms takeover with isHandover = true carrying the OLD remote queue
        now += 200L
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r2",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remoteWaveState(), YnisonStateVersion("rev-pre-handover", now)),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-me",
                ),
                isHandover = true,
            ),
        )
        runCurrent()

        assertTrue(engine.snapshot.value.isActive)
        // Must NOT have adopted the remote queue!
        assertTrue(bridge.calls.none { it.startsWith("adopt:") })
        // Must have published UpdateState with our local snapshot!
        val updateReq = assertIs<YnisonV2Request.PlayerStateUpdate>(socket.sentRequests.last())
        val updateState = assertIs<YnisonPlayerStateUpdateKind.UpdateState>(updateReq.command)
        val publishedQueue = assertIs<YnisonQueue.WaveQueue>(updateState.state.queue)
        assertEquals("loc-2", publishedQueue.playableList[publishedQueue.currentPlayableIndex].track.id)
        engine.stop()
    }

    @Test
    fun all13ForwardedCommandsWindowIndexTranslationAndRevisionConflictRepublish() = runTest {
        var now = 40_000L
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
        )

        val largeLocal = localSnapshot(count = 250, index = 120, isPlaying = true, positionMs = 15_000L)
        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { largeLocal },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        val connectReq = assertIs<YnisonV2Request.Connect>(socket.sentRequests.single())
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = connectReq.playerStateSnapshot,
                    devices = listOf(device("dev-me")),
                    activeDeviceId = "dev-me",
                ),
            ),
        )
        runCurrent()

        // Publish local state so we know the exact revision and window offset (250 tracks, index 120 -> window starts at 45)
        engine.publishLocalState(largeLocal)
        runCurrent()
        val updateReq = assertIs<YnisonV2Request.PlayerStateUpdate>(socket.sentRequests.last())
        val rev = updateReq.version.revision

        // 1..9 non-indexed commands (dispatched one by one so coalescing doesn't drop Play/Pause in test)
        suspend fun sendCmd(cmd: YnisonPlayerCommand, expectedRev: String = rev) {
            socket.emit(YnisonV2Event.ForwardedPlayerCommand("c", expectedRev, cmd))
            runCurrent()
        }

        sendCmd(YnisonPlayerCommand.Play)
        sendCmd(YnisonPlayerCommand.Pause)
        sendCmd(YnisonPlayerCommand.Next)
        sendCmd(YnisonPlayerCommand.Prev(force = true))
        sendCmd(YnisonPlayerCommand.Seek(77_000L))
        sendCmd(YnisonPlayerCommand.SetRepeatMode(YnisonRepeatMode.REPEAT_MODE_ONE))
        sendCmd(YnisonPlayerCommand.SetShuffleMode(YnisonShuffleMode.SHUFFLE_MODE_ON))
        sendCmd(YnisonPlayerCommand.SetPlaybackSpeed(1.25))
        sendCmd(
            YnisonPlayerCommand.PerformPlaybackRequest(
                analyticsContext = YnisonAnalyticsContext(from = "remote"),
                request = YnisonPlaybackStartRequest.PlayAlbum(albumId = "999"),
            ),
        )

        // 10..13 index-based commands: window[0] == full[45], window[10] == full[55], window[20] == full[65]
        sendCmd(YnisonPlayerCommand.PlayItem(index = 10))
        sendCmd(
            YnisonPlayerCommand.AddTracksToQueue(
                tracks = listOf(YnisonTrackRef("new-1")),
                insertIndex = 5,
                trackSource = YnisonTrackSource.PhonotekaSource(YnisonPhonotekaEntity.Album("100")),
            ),
        )
        sendCmd(YnisonPlayerCommand.MoveInQueue(sourceIndex = 2, destinationIndex = 8))
        sendCmd(YnisonPlayerCommand.RemoveFromQueue(indices = listOf(0, 20)))

        assertTrue("play" in bridge.calls)
        assertTrue("pause" in bridge.calls)
        assertTrue("next" in bridge.calls)
        assertTrue("prev:true" in bridge.calls)
        assertTrue("seek:77000" in bridge.calls)
        assertTrue("repeat:One" in bridge.calls)
        assertTrue("shuffle:true" in bridge.calls)
        assertTrue("speed:1.25" in bridge.calls)
        assertTrue("startSource:PlayAlbum" in bridge.calls)
        assertTrue("playItem:55" in bridge.calls)
        assertTrue("addTracks:1:50" in bridge.calls)
        assertTrue("move:47->53" in bridge.calls)
        assertTrue("remove:45,65" in bridge.calls)

        // Revision mismatch on PlayItem -> does NOT invoke bridge, re-publishes authoritative UpdateState!
        val callsBeforeMismatch = bridge.calls.size
        val sentBeforeMismatch = socket.sentRequests.size
        sendCmd(YnisonPlayerCommand.PlayItem(index = 3), expectedRev = "stale-revision-xyz")

        assertEquals(callsBeforeMismatch, bridge.calls.size)
        assertEquals(sentBeforeMismatch + 1, socket.sentRequests.size)
        assertIs<YnisonV2Request.PlayerStateUpdate>(socket.sentRequests.last())
        engine.stop()
    }

    @Test
    fun echoSuppressionForStatusVolumeAndProgressThrottlingNormalVsSafeMode() = runTest {
        var now = 50_000L
        var safeMode = false
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
            isSafeMode = { safeMode },
        )

        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { localSnapshot(positionMs = 10_000L) },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        val connectReq = assertIs<YnisonV2Request.Connect>(socket.sentRequests.single())
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = connectReq.playerStateSnapshot,
                    devices = listOf(device("dev-me", volume = 0.8)),
                    activeDeviceId = "dev-me",
                ),
            ),
        )
        runCurrent()

        // Incoming DeviceStatesUpdate sets local volume to 0.5 -> calls bridge, subsequent reportLocalVolume(0.5) must NOT bounce VolumeCommand back
        val sentBeforeVol = socket.sentRequests.size
        socket.emit(YnisonV2Event.DeviceStatesUpdate("d1", listOf(device("dev-me", volume = 0.5))))
        runCurrent()
        assertTrue("volume:0.5" in bridge.calls)

        engine.reportLocalVolume(0.5)
        runCurrent()
        assertEquals(sentBeforeVol, socket.sentRequests.size)

        // Meaningful local volume change (> 0.01) DOES send VolumeCommand
        engine.reportLocalVolume(0.65)
        runCurrent()
        val volReq = assertIs<YnisonV2Request.Volume>(socket.sentRequests.last())
        assertEquals(0.65, volReq.volume)

        // Progress throttling: duration <= 0 suppressed
        val sentBeforeProg = socket.sentRequests.size
        engine.reportLocalProgress(positionMs = 5_000L, durationMs = 0L, paused = false, speed = 1.0)
        assertEquals(sentBeforeProg, socket.sentRequests.size)

        // Normal mode: 1s elapsed -> expected 11_000ms; reporting 12_500ms (drift 1500 <= 2000) is suppressed
        now += 1_000L
        engine.reportLocalProgress(positionMs = 12_500L, durationMs = 180_000L, paused = false, speed = 1.0)
        assertEquals(sentBeforeProg, socket.sentRequests.size)

        // Drift 3_000ms (> 2_000ms normal) triggers send
        engine.reportLocalProgress(positionMs = 14_000L, durationMs = 180_000L, paused = false, speed = 1.0)
        assertEquals(sentBeforeProg + 1, socket.sentRequests.size)

        // Safe Mode: threshold is 4_000ms -> drift 3_000ms is suppressed, drift 4_500ms triggers send
        safeMode = true
        val sentBeforeSafe = socket.sentRequests.size
        now += 1_000L // expected 15_000ms
        engine.reportLocalProgress(positionMs = 18_000L, durationMs = 180_000L, paused = false, speed = 1.0)
        assertEquals(sentBeforeSafe, socket.sentRequests.size)

        engine.reportLocalProgress(positionMs = 19_600L, durationMs = 180_000L, paused = false, speed = 1.0)
        assertEquals(sentBeforeSafe + 1, socket.sentRequests.size)

        // Exact status echo is suppressed
        val sentBeforeEcho = socket.sentRequests.size
        engine.publishLocalPlayingStatus(YnisonPlayingStatus(19_601L, 180_000L, paused = false, playbackSpeed = 1.0))
        assertEquals(sentBeforeEcho, socket.sentRequests.size)
        engine.stop()
    }

    @Test
    fun runtimeConnectionTypeSwitchAndFallbackReconnectOnSendFailure() = runTest {
        var now = 60_000L
        var failNextSessionParams = false
        val connector = FakeConnector { _, _ ->
            FakeSocketConnection(
                failOnSendPredicate = { req -> failNextSessionParams && req is YnisonV2Request.SessionParams },
            )
        }
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = RecordingBridge(),
            scope = backgroundScope,
            clockMs = { now },
        )

        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me", YnisonConnectionType.STANDARD) },
            initialLocalProvider = { null },
            initialVolumeProvider = { 1.0 },
        )
        runCurrent()

        val firstSocket = connector.sockets.single()
        firstSocket.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remoteWaveState(), YnisonStateVersion("rev-1", now)),
                    devices = listOf(device("dev-me")),
                    activeDeviceId = null,
                ),
            ),
        )
        runCurrent()

        // Switch STANDARD -> PRIVATE_GROUP over existing socket -> immediately flips isActive = true
        assertFalse(engine.snapshot.value.isActive)
        engine.setConnectionType(YnisonConnectionType.PRIVATE_GROUP)
        runCurrent()
        val paramsReq = assertIs<YnisonV2Request.SessionParams>(firstSocket.sentRequests.last())
        assertEquals(YnisonConnectionType.PRIVATE_GROUP, paramsReq.connectionType)
        assertEquals(YnisonConnectionType.PRIVATE_GROUP, engine.snapshot.value.connectionType)
        assertTrue(engine.snapshot.value.isActive)

        // If socket rejects/fails SessionParams -> reconnects cleanly with new connectionType
        failNextSessionParams = true
        engine.setConnectionType(YnisonConnectionType.STANDARD)
        runCurrent()
        assertEquals(2, connector.sockets.size)
        assertEquals(YnisonConnectionType.STANDARD, connector.profiles.last().connectionType)
        engine.stop()
    }

    @Test
    fun errorHandlingV1FallbackDisplacedRebalanceProtectionGuardAndOfflineFlush() = runTest {
        var now = 100_000L
        val guard = ApiProtectionGuard(nowMs = { now })
        val connector = FakeConnector()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = RecordingBridge(),
            scope = backgroundScope,
            protectionGuard = guard,
            clockMs = { now },
            reconnectPolicy = YnisonReconnectPolicy(
                protectionGuard = guard,
                clock = { now },
                jitterProvider = { 0L },
            ),
        )

        // Start while protection guard is active -> PausedByProtection until cooldown expires
        guard.restorePersistedCooldown(untilEpochMs = now + 5_000L, kind = ProtectionEventKind.RateLimited)
        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { null },
            initialVolumeProvider = { 1.0 },
        )
        runCurrent()
        assertEquals(YnisonConnectionState.PausedByProtection, engine.snapshot.value.connectionState)
        assertEquals(now + 5_000L, engine.snapshot.value.protectionRetryAtMs)
        assertEquals(0, connector.sockets.size)

        // Queue an offline edit while not connected
        val offlineSnap = localSnapshot(count = 2, index = 1, isPlaying = true)
        engine.publishLocalState(offlineSnap)

        // Advance past cooldown -> connects!
        now += 5_000L
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(1, connector.sockets.size)
        val socket1 = connector.sockets[0]
        val connect1 = assertIs<YnisonV2Request.Connect>(socket1.sentRequests.single())

        // Server responds with us active -> offline unsent edit flushes!
        socket1.emit(
            YnisonV2Event.FullState(
                rid = "r1",
                fullState = YnisonFullState(
                    playerState = connect1.playerStateSnapshot,
                    devices = listOf(device("dev-me"), device("dev-v1")),
                    activeDeviceId = "dev-me",
                ),
            ),
        )
        runCurrent()
        assertTrue(socket1.sentRequests.any { it is YnisonV2Request.PlayerStateUpdate })

        // Switch to passive (dev-v1 active), then receive 400090004 ACTIVE_DEVICE_USES_V1 -> non-fatal flag set
        socket1.emit(
            YnisonV2Event.FullState(
                rid = "r2",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(remoteWaveState(), YnisonStateVersion("rev-v1", now)),
                    devices = listOf(device("dev-me"), device("dev-v1")),
                    activeDeviceId = "dev-v1",
                ),
            ),
        )
        runCurrent()
        socket1.emit(
            YnisonV2Event.ServerError(
                YnisonServerError(
                    message = "v1 active",
                    grpcCode = 9,
                    ynisonErrorCode = "400090004",
                    contractCode = "CONTRACT_V1_FALLBACK_REQUIRED",
                    reason = "ACTIVE_DEVICE_USES_V1",
                    commandApplied = false,
                ),
            ),
        )
        runCurrent()
        assertEquals(YnisonConnectionState.Connected, engine.snapshot.value.connectionState)
        assertTrue(engine.snapshot.value.v1IncompatibleActiveDevice)

        // Taking over clears v1IncompatibleActiveDevice
        socket1.emit(
            YnisonV2Event.FullState(
                rid = "r3",
                fullState = YnisonFullState(
                    playerState = connect1.playerStateSnapshot,
                    devices = listOf(device("dev-me"), device("dev-v1")),
                    activeDeviceId = "dev-me",
                ),
            ),
        )
        runCurrent()
        assertFalse(engine.snapshot.value.v1IncompatibleActiveDevice)

        // Rebalance 300100001 -> immediate reconnect to socket 2
        socket1.emit(YnisonV2Event.ServerError(YnisonServerError(message = "rebalance", ynisonErrorCode = "300100001")))
        runCurrent()
        assertEquals(2, connector.sockets.size)

        // Displaced 400090001 -> terminal Displaced state, no further reconnect
        val socket2 = connector.sockets[1]
        socket2.emit(YnisonV2Event.ServerError(YnisonServerError(message = "displaced", ynisonErrorCode = "400090001")))
        runCurrent()
        assertEquals(YnisonConnectionState.Displaced, engine.snapshot.value.connectionState)
        assertEquals(2, connector.sockets.size)
        engine.stop()
    }

    @Test
    fun switchHereTakeoverWithNullLocalSnapshotAdoptsServerQueueWithDurationAndExtrapolatedPos() = runTest {
        var now = 80_000L
        val connector = FakeConnector()
        val bridge = RecordingBridge()
        val engine = YnisonSessionEngine(
            connector = connector,
            bridge = bridge,
            scope = backgroundScope,
            clockMs = { now },
        )

        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { profile("dev-me") },
            initialLocalProvider = { null },
            initialVolumeProvider = { 1.0 },
        )
        runCurrent()
        val socket = connector.sockets.single()

        // Start passive while dev-phone is active
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r-passive",
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(
                        state = remoteWaveState(progressMs = 15_000L, durationMs = 240_000L, paused = false),
                        version = YnisonStateVersion("rev-phone", now),
                    ),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-phone",
                ),
            ),
        )
        runCurrent()
        assertFalse(engine.snapshot.value.isActive)

        // User taps "Switch here" -> requestLocalTakeover(null)
        engine.requestLocalTakeover(null)
        runCurrent()
        val activeReq = assertIs<YnisonV2Request.ActiveDevice>(socket.sentRequests.last())
        assertEquals("dev-me", activeReq.deviceId)

        // Server responds with FullState(activeDeviceId = "dev-me", isHandover = false) 2s later
        now += 2_000L
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r-switched",
                isHandover = false,
                fullState = YnisonFullState(
                    playerState = YnisonPlayerStateSnapshot(
                        state = remoteWaveState(progressMs = 15_000L, durationMs = 240_000L, paused = false),
                        version = YnisonStateVersion("rev-phone", now - 2_000L),
                    ),
                    devices = listOf(device("dev-me"), device("dev-phone")),
                    activeDeviceId = "dev-me",
                ),
            ),
        )
        runCurrent()

        assertTrue(engine.snapshot.value.isActive)
        val handover = assertNotNull(bridge.lastHandover)
        assertEquals(17_000L, handover.second)
        assertFalse(handover.third)
        assertEquals(240_000L, bridge.lastHandoverDurationMs)
        engine.stop()
    }
}
