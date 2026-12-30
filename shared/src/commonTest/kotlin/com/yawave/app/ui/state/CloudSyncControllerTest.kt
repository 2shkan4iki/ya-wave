package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.ProtectionBlockScope
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.network.reporting.PlayEventPayload
import com.yawave.app.network.reporting.PlayReportingTransport
import com.yawave.app.network.ynison.ConnectedYnisonSocket
import com.yawave.app.network.ynison.YnisonConnectionType
import com.yawave.app.network.ynison.YnisonDevice
import com.yawave.app.network.ynison.YnisonDeviceCapabilities
import com.yawave.app.network.ynison.YnisonDeviceInfo
import com.yawave.app.network.ynison.YnisonDeviceProfile
import com.yawave.app.network.ynison.YnisonDeviceType
import com.yawave.app.network.ynison.YnisonFallbackMeta
import com.yawave.app.network.ynison.YnisonFullState
import com.yawave.app.network.ynison.YnisonPlayerCommand
import com.yawave.app.network.ynison.YnisonPlayerOptions
import com.yawave.app.network.ynison.YnisonPlayerState
import com.yawave.app.network.ynison.YnisonPlayerStateSnapshot
import com.yawave.app.network.ynison.YnisonPlayerStateUpdateKind
import com.yawave.app.network.ynison.YnisonPlayingStatus
import com.yawave.app.network.ynison.YnisonQueue
import com.yawave.app.network.ynison.YnisonRedirectResponse
import com.yawave.app.network.ynison.YnisonRepeatMode
import com.yawave.app.network.ynison.YnisonSocketConnection
import com.yawave.app.network.ynison.YnisonSocketConnector
import com.yawave.app.network.ynison.YnisonStateVersion
import com.yawave.app.network.ynison.YnisonTrackPlayable
import com.yawave.app.network.ynison.YnisonTrackRef
import com.yawave.app.network.ynison.YnisonTrackSource
import com.yawave.app.network.ynison.YnisonTrackSourceEntry
import com.yawave.app.network.ynison.YnisonV2Event
import com.yawave.app.network.ynison.YnisonV2Request
import com.yawave.app.network.ynison.YnisonWaveEntity
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncControllerTest {

    private class FakeSocketConnection : YnisonSocketConnection {
        private val _events = Channel<YnisonV2Event>(Channel.UNLIMITED)
        override val events: ReceiveChannel<YnisonV2Event> = _events

        val sentRequests = mutableListOf<YnisonV2Request>()
        var closedReason: String? = null

        suspend fun emit(event: YnisonV2Event) {
            _events.send(event)
        }

        override suspend fun send(request: YnisonV2Request) {
            sentRequests.add(request)
        }

        override suspend fun close(reason: String) {
            closedReason = reason
            _events.close()
        }
    }

    private class FakeConnector : YnisonSocketConnector {
        val sockets = mutableListOf<FakeSocketConnection>()
        val profiles = mutableListOf<YnisonDeviceProfile>()

        override suspend fun connect(token: String, profile: YnisonDeviceProfile): ConnectedYnisonSocket {
            val socket = FakeSocketConnection()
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

    private class RecordingPlayReportingTransport : PlayReportingTransport {
        val reportedPlays = mutableListOf<PlayEventPayload>()
        val savedProgress = mutableListOf<String>()

        override suspend fun reportPlays(
            plays: List<PlayEventPayload>,
            clientNowIso: String,
        ): Result<Unit> {
            reportedPlays.addAll(plays)
            return Result.success(Unit)
        }

        override suspend fun saveStreamProgress(
            trackId: String,
            positionSec: Long,
            trackLengthSec: Long,
            finished: Boolean,
            timestampIso: String,
        ): Result<Unit> {
            savedProgress.add("$trackId:$positionSec:$finished")
            return Result.success(Unit)
        }
    }

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state

        var loadCount = 0
        var playCount = 0
        var pauseCount = 0
        var lastPlaybackRate = 1f

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadCount++
            _state.value = _state.value.copy(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
            )
        }

        override fun play() {
            playCount++
            _state.value = _state.value.copy(status = PlaybackStatus.Playing)
        }

        override fun pause() {
            pauseCount++
            _state.value = _state.value.copy(status = PlaybackStatus.Paused)
        }

        override fun stop() {
            _state.value = _state.value.copy(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            _state.value = _state.value.copy(positionSec = positionSec)
        }

        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
            lastPlaybackRate = rate
        }

        override fun release() {}
    }

    private fun testApi(
        scheduler: TestCoroutineScheduler,
        paths: MutableList<String> = mutableListOf(),
        extraHandler: ((String) -> Pair<HttpStatusCode, String>?)? = null,
    ): YaMusicApi {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(scheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                paths.add(path)
                val custom = extraHandler?.invoke(path)
                if (custom != null) {
                    respond(
                        content = custom.second,
                        status = custom.first,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                } else if (path.endsWith("/tracks")) {
                    respond(
                        content = """
                            {
                              "result": [
                                {"id": "t1", "title": "Track One", "durationMs": 180000, "albums": [{"id": 101, "title": "Alb 1"}], "artists": [{"id": 1, "name": "Artist 1"}]},
                                {"id": "t2", "title": "Track Two", "durationMs": 200000, "albums": [{"id": 102, "title": "Alb 2"}], "artists": [{"id": 2, "name": "Artist 2"}]},
                                {"id": "w1", "title": "Wave 1", "durationMs": 180000, "albums": [{"id": 201}], "artists": [{"id": 10, "name": "Wave Artist"}]},
                                {"id": "w2", "title": "Wave 2", "durationMs": 190000, "albums": [{"id": 202}], "artists": [{"id": 10, "name": "Wave Artist"}]},
                                {"id": "w3", "title": "Wave Recommended", "durationMs": 210000, "albums": [{"id": 203}], "artists": [{"id": 10, "name": "Wave Artist"}]}
                              ]
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                } else {
                    respond(
                        content = """{"result": {}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            }
        }
        return YaMusicApi(
            client = HttpClient(engine),
            protectionGuard = ApiProtectionGuard(sleepMs = {}),
        ).also {
            it.setToken("test-oauth-token")
        }
    }

    private fun plusAccount(): AccountStatusResult = AccountStatusResult(
        account = AccountInfo(uid = 12345L, login = "tester", displayName = "Tester"),
        plus = PlusInfo(hasPlus = true),
    )

    private fun device(id: String, title: String, volume: Double = 0.8): YnisonDevice = YnisonDevice(
        info = YnisonDeviceInfo(
            deviceId = id,
            title = title,
            type = YnisonDeviceType.ANDROID,
            appName = "Yandex Music",
            appVersion = "1.0",
        ),
        capabilities = YnisonDeviceCapabilities(
            canBePlayer = true,
            canBeRemoteController = true,
            canBeVolumeControlled = true,
        ),
        volume = volume,
    )

    private fun fullStateEvent(
        activeDeviceId: String?,
        myDeviceId: String,
        trackIds: List<String>,
        currentIndex: Int = 0,
        progressMs: Long = 10_000L,
        durationMs: Long = 180_000L,
        paused: Boolean = false,
        speed: Double = 1.0,
        isHandover: Boolean = false,
        waveSessionId: String? = null,
        nextRecommendedId: String? = null,
        revision: String = "rev-1",
        timestampMs: Long = 1_000_000L,
    ): YnisonV2Event.FullState {
        val playables = trackIds.map { id ->
            YnisonTrackPlayable(track = YnisonTrackRef(id = id), trackSourceKey = 0)
        }
        val waveEntity = waveSessionId?.let { sid ->
            YnisonWaveEntity(
                sessionId = sid,
                seeds = listOf("user:onyourwave"),
                nextRecommendedPlayable = nextRecommendedId?.let {
                    YnisonTrackPlayable(track = YnisonTrackRef(id = it), trackSourceKey = 0)
                },
            )
        }
        val source = if (waveEntity != null) {
            YnisonTrackSource.WaveSource(seeds = listOf("user:onyourwave"))
        } else {
            YnisonTrackSource.PhonotekaSource(
                entity = com.yawave.app.network.ynison.YnisonPhonotekaEntity.Album(id = "101"),
            )
        }
        return YnisonV2Event.FullState(
            rid = "rid-1",
            isHandover = isHandover,
            fullState = YnisonFullState(
                activeDeviceId = activeDeviceId,
                devices = listOf(
                    device(myDeviceId, "YaWave"),
                    device("remote-phone", "Remote Phone", volume = 0.7),
                ),
                playerState = YnisonPlayerStateSnapshot(
                    version = YnisonStateVersion(revision = revision, actionTimestampMs = timestampMs),
                    state = YnisonPlayerState(
                        playingStatus = YnisonPlayingStatus(
                            progressMs = progressMs,
                            durationMs = durationMs,
                            paused = paused,
                            playbackSpeed = speed,
                        ),
                        queue = YnisonQueue.WaveQueue(
                            currentPlayableIndex = currentIndex,
                            livePlayableIndex = if (waveEntity != null) currentIndex else playables.size,
                            playableList = playables,
                            waveEntity = waveEntity,
                            trackSources = listOf(YnisonTrackSourceEntry(key = 0, source = source)),
                        ),
                        options = YnisonPlayerOptions(repeatMode = YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT),
                        fallbackMeta = YnisonFallbackMeta(title = "Fallback Title"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun smartBackgroundPolicyMutesAndDisconnectsPassiveButKeepsActivePlaybackAlive() = runTest {
        val connector = FakeConnector()
        val store = AppStore(
            api = testApi(testScheduler),
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = RecordingPlayReportingTransport(),
            cloudSyncClockMs = { testScheduler.currentTime },
            cloudSyncIsMobile = { true },
        )
        runCurrent()

        assertEquals(1, connector.sockets.size)
        val socket1 = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket1.emit(fullStateEvent(activeDeviceId = "remote-phone", myDeviceId = myId, trackIds = listOf("t1")))
        runCurrent()
        assertEquals(CloudSyncConnectionState.Connected, store.state.value.cloudSync.connectionState)

        // Passive background -> sends muteEventsIfPassive=true, then disconnects after 45s mobile grace.
        store.cloudSyncController.setAppForeground(false)
        runCurrent()
        assertTrue(
            socket1.sentRequests.any { it is YnisonV2Request.SessionParams && it.muteEventsIfPassive },
            "Expected SessionParams(muteEventsIfPassive=true) on background",
        )

        advanceTimeBy(CloudSyncController.MOBILE_BACKGROUND_GRACE_MS + 100L)
        runCurrent()
        assertEquals(CloudSyncConnectionState.Disconnected, store.state.value.cloudSync.connectionState)
        assertEquals("stopped", socket1.closedReason)

        // Returning to foreground reconnects.
        store.cloudSyncController.setAppForeground(true)
        runCurrent()
        assertEquals(2, connector.sockets.size)
        val socket2 = connector.sockets[1]
        socket2.emit(fullStateEvent(activeDeviceId = myId, myDeviceId = myId, trackIds = listOf("t1")))
        runCurrent()

        // Start local playback -> going background must NOT disconnect even after grace period!
        store.playQueue(listOf(Track(id = "t1", title = "Track One", durationMs = 180_000L)))
        runCurrent()
        assertTrue(store.state.value.player.isPlaying)

        store.cloudSyncController.setAppForeground(false)
        advanceTimeBy(CloudSyncController.MOBILE_BACKGROUND_GRACE_MS * 2)
        runCurrent()
        assertEquals(CloudSyncConnectionState.Connected, store.state.value.cloudSync.connectionState)
        assertEquals(null, socket2.closedReason)

        store.release()
    }

    @Test
    fun remoteMirroringRoutesAllAppStoreCommandsWithoutStartingLocalAudio() = runTest {
        val connector = FakeConnector()
        val audio = FakeAudioPlayer()
        val store = AppStore(
            api = testApi(testScheduler),
            scope = backgroundScope,
            initialAccount = plusAccount(),
            audioPlayer = audio,
            ynisonConnector = connector,
            playReportingTransport = RecordingPlayReportingTransport(),
            cloudSyncClockMs = { 10_000L + testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                progressMs = 10_000L,
                paused = false,
            ),
        )
        runCurrent()

        assertTrue(store.state.value.cloudSync.isRemoteControlling)
        assertEquals("t1", store.state.value.player.currentTrack?.id)
        assertEquals("Track One", store.state.value.player.currentTrack?.title)
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(0, audio.loadCount)
        assertEquals(0, audio.playCount)

        // Advance time by 1500ms -> remote timeline interpolation ticks smoothly.
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue(store.playbackPositionSec.value >= 11f, "Expected interpolated position >= 11s, got ${store.playbackPositionSec.value}")

        socket.sentRequests.clear()

        // Exercise remote controls through AppStore.
        store.togglePlayPause()
        store.nextTrack()
        store.seekToPosition(30f)
        store.setVolume(0.4f)
        store.removeFromQueue(listOf(1))
        store.moveQueueItem(0, 1)
        store.setPlaybackSpeed(1.5f)
        runCurrent()

        val commands = socket.sentRequests
            .filterIsInstance<YnisonV2Request.PlayerCommandRequest>()
            .map { it.command }
        assertTrue(commands.any { it == YnisonPlayerCommand.Pause })
        assertTrue(commands.any { it == YnisonPlayerCommand.Next })
        assertTrue(commands.any { it == YnisonPlayerCommand.Seek(30_000L) })
        assertTrue(commands.any { it == YnisonPlayerCommand.RemoveFromQueue(listOf(1)) })
        assertTrue(commands.any { it == YnisonPlayerCommand.MoveInQueue(0, 1) })
        assertTrue(commands.any { it == YnisonPlayerCommand.SetPlaybackSpeed(1.5) })

        val volReq = socket.sentRequests.filterIsInstance<YnisonV2Request.Volume>().lastOrNull()
        assertEquals("remote-phone", volReq?.deviceId)
        assertEquals(0.4, volReq?.volume ?: -1.0, 0.01)

        // Local audio player was never started!
        assertEquals(0, audio.loadCount)
        assertEquals(0, audio.playCount)

        store.release()
    }

    @Test
    fun handoverToLocalAndLocalTakeoverOnPlayQueue() = runTest {
        val connector = FakeConnector()
        val audio = FakeAudioPlayer()
        val store = AppStore(
            api = testApi(testScheduler),
            scope = backgroundScope,
            initialAccount = plusAccount(),
            audioPlayer = audio,
            ynisonConnector = connector,
            playReportingTransport = RecordingPlayReportingTransport(),
            cloudSyncClockMs = { 10_000L + testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId

        // Start mirroring remote device.
        socket.emit(fullStateEvent(activeDeviceId = "remote-phone", myDeviceId = myId, trackIds = listOf("t1", "t2")))
        runCurrent()
        assertTrue(store.state.value.cloudSync.isRemoteControlling)

        // Handover TO this device (paused=true so local audio stream resolution is not required in unit test).
        socket.emit(
            fullStateEvent(
                activeDeviceId = myId,
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                currentIndex = 1,
                progressMs = 15_000L,
                paused = true,
                speed = 1.25,
                isHandover = true,
                revision = "rev-2",
            ),
        )
        runCurrent()

        assertFalse(store.state.value.cloudSync.isRemoteControlling)
        assertEquals("t2", store.state.value.player.currentTrack?.id)
        assertEquals(1.25f, store.state.value.player.playbackSpeed)
        assertEquals(1.25f, audio.lastPlaybackRate)
        assertEquals(15f, store.playbackPositionSec.value, 0.5f)
        assertFalse(store.state.value.player.isPlaying)

        // Switch back to remote, then play a new local queue -> triggers ActiveDevice takeover.
        socket.emit(fullStateEvent(activeDeviceId = "remote-phone", myDeviceId = myId, trackIds = listOf("t1"), revision = "rev-3"))
        runCurrent()
        assertTrue(store.state.value.cloudSync.isRemoteControlling)

        socket.sentRequests.clear()
        store.playQueue(listOf(Track(id = "local-1", title = "Local Track", durationMs = 150_000L)))
        runCurrent()

        val takeover = socket.sentRequests.filterIsInstance<YnisonV2Request.ActiveDevice>().lastOrNull()
        assertEquals(myId, takeover?.deviceId)

        store.release()
    }

    @Test
    fun waveSessionContinuityUsesRecommendedNextAndSessionNextWithoutCallingSessionNew() = runTest {
        val paths = mutableListOf<String>()
        val api = testApi(testScheduler, paths) { path ->
            if (path.endsWith("/rotor/session/wave-sess-99/tracks")) {
                HttpStatusCode.OK to """
                    {
                      "radioSessionId": "wave-sess-99",
                      "batchId": "b-next",
                      "sequence": [
                        {"track": {"id": "w4", "title": "Wave 4", "durationMs": 180000, "albums": [{"id": 204}], "artists": [{"id": 10, "name": "Wave Artist"}]}}
                      ]
                    }
                """.trimIndent()
            } else {
                null
            }
        }
        val connector = FakeConnector()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = RecordingPlayReportingTransport(),
            cloudSyncClockMs = { 10_000L + testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId

        // Handover a Wave session with nextRecommendedId = "w3".
        socket.emit(
            fullStateEvent(
                activeDeviceId = myId,
                myDeviceId = myId,
                trackIds = listOf("w1", "w2"),
                currentIndex = 1,
                paused = true,
                isHandover = true,
                waveSessionId = "wave-sess-99",
                nextRecommendedId = "w3",
            ),
        )
        runCurrent()

        assertTrue(store.state.value.player.isWaveQueue)
        assertEquals("wave-sess-99", store.activeWaveSessionId)
        assertTrue(paths.none { it.endsWith("/rotor/session/new") }, "Handover must NOT call /rotor/session/new")

        // First maybeFetchMoreWaveTracks appends pendingRemoteWaveRecommended ("w3") without HTTP.
        store.maybeFetchMoreWaveTracks()
        runCurrent()
        assertEquals(listOf("w1", "w2", "w3"), store.state.value.player.queue.map { it.id })
        assertTrue(paths.none { it.endsWith("/rotor/session/new") })
        assertTrue(paths.none { it.endsWith("/rotor/session/wave-sess-99/tracks") })

        // Second maybeFetchMoreWaveTracks fetches via WaveSession.Next("wave-sess-99").
        store.maybeFetchMoreWaveTracks()
        runCurrent()
        store.waveMoreJob?.join()
        runCurrent()
        assertTrue(paths.any { it.endsWith("/rotor/session/wave-sess-99/tracks") })
        assertTrue(paths.none { it.endsWith("/rotor/session/new") })
        assertTrue(store.state.value.player.queue.any { it.id == "w4" })

        store.release()
    }

    @Test
    fun playReporterTrailerModeSafeModeAndWaveOnlyProtectionGuards() = runTest {
        val connector = FakeConnector()
        val reportingTransport = RecordingPlayReportingTransport()
        val api = testApi(testScheduler)
        val freeAccount = AccountStatusResult(
            account = AccountInfo(uid = 999L, login = "free", displayName = "Free"),
            plus = PlusInfo(hasPlus = false),
        )
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = freeAccount,
            ynisonConnector = connector,
            playReportingTransport = reportingTransport,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        assertEquals(SubscriptionTier.Free, api.protectionGuard.state.value.tier)
        assertTrue(api.protectionGuard.state.value.tier.isRestrictedSafeMode)

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(fullStateEvent(activeDeviceId = myId, myDeviceId = myId, trackIds = listOf("t1")))
        runCurrent()
        assertEquals(CloudSyncConnectionState.Connected, store.state.value.cloudSync.connectionState)

        // WaveOnly shadowban block must NOT kill Ynison WS.
        api.protectionGuard.recordWaveShadowban()
        runCurrent()
        assertEquals(ProtectionBlockScope.WaveOnly, api.protectionGuard.state.value.blockScope)
        assertEquals(CloudSyncConnectionState.Connected, store.state.value.cloudSync.connectionState)
        assertEquals(null, socket.closedReason)

        // Clear cooldown so BackgroundAuto play reporting is unblocked for the PlayReporter check below.
        api.protectionGuard.clearCooldownManually()
        runCurrent()

        // Trailer mode suppresses PlayReporter and skips publishing trailer tracks.
        socket.sentRequests.clear()
        store.playQueueInternal(
            tracks = listOf(Track(id = "trailer-1", title = "Trailer", durationMs = 30_000L)),
            startIndex = 0,
            trailerMode = true,
        )
        runCurrent()
        assertTrue(store.cloudSyncController.playReporter.isSuppressed)
        assertTrue(socket.sentRequests.none { it is YnisonV2Request.PlayerStateUpdate })

        // Normal local playback reports play events to PlayReportingTransport.
        store.playQueue(
            tracks = listOf(
                Track(id = "t1", title = "Track One", durationMs = 180_000L),
                Track(id = "t2", title = "Track Two", durationMs = 200_000L),
            ),
            startIndex = 0,
        )
        runCurrent()
        assertFalse(store.cloudSyncController.playReporter.isSuppressed)

        // Advance playback & skip to next track -> PlayReporter emits started + ended events.
        store.cloudSyncController.onLocalProgressTick(
            positionMs = 15_000L,
            durationMs = 180_000L,
            isPlaying = true,
            speed = 1.0,
        )
        store.nextTrack()
        store.cloudSyncController.playReporter.flushNow()
        runCurrent()
        assertTrue(
            reportingTransport.reportedPlays.any { it.trackId == "t1" },
            "Expected PlayReporter to report play for t1, got ${reportingTransport.reportedPlays}",
        )

        // Offline mode disconnects WS cleanly and suppresses PlayReporter.
        store.setOfflineMode(true)
        runCurrent()
        assertEquals(CloudSyncConnectionState.Disconnected, store.state.value.cloudSync.connectionState)
        assertTrue(store.cloudSyncController.playReporter.isSuppressed)

        store.release()
    }

    @Test
    fun switchHereFromRemoteControlAdoptsQueueAndStartsLocalAudio() = runTest {
        val connector = FakeConnector()
        val reportingTransport = RecordingPlayReportingTransport()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = reportingTransport,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId

        // Remote phone is playing t1, t2
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                currentIndex = 1,
                paused = false,
                progressMs = 20_000L,
            ),
        )
        runCurrent()
        assertTrue(store.cloudSyncController.isRemoteControlling)
        assertTrue(reportingTransport.reportedPlays.isEmpty())

        // User taps "Switch here"
        socket.sentRequests.clear()
        store.cloudSyncController.takeOverPlaybackHere()
        runCurrent()
        val activeReq = assertIs<YnisonV2Request.ActiveDevice>(socket.sentRequests.last())
        assertEquals(myId, activeReq.deviceId)

        // Server confirms activeDeviceId = myId (even with isHandover = false)
        socket.emit(
            fullStateEvent(
                activeDeviceId = myId,
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                currentIndex = 1,
                paused = false,
                progressMs = 20_000L,
                isHandover = false,
            ),
        )
        runCurrent()

        assertFalse(store.cloudSyncController.isRemoteControlling)
        assertEquals("t2", store.state.value.player.currentTrack?.id)
        assertEquals(20f, store.playbackPositionSec.value, 0.5f)
        assertTrue(store.state.value.player.isPlaying)
        assertTrue(
            reportingTransport.reportedPlays.any { it.trackId == "t2" && it.changeReason == null },
            "Expected local playback start for t2 after Switch here, got ${reportingTransport.reportedPlays}",
        )

        store.release()
    }

    @Test
    fun activeDevicePublishesStateBackAfterExecutingForwardedRemoteCommands() = runTest {
        val connector = FakeConnector()
        val reportingTransport = RecordingPlayReportingTransport()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = reportingTransport,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(fullStateEvent(activeDeviceId = myId, myDeviceId = myId, trackIds = listOf("t1", "t2")))
        runCurrent()

        store.playQueue(
            tracks = listOf(
                Track(id = "t1", title = "Track One", durationMs = 180_000L),
                Track(id = "t2", title = "Track Two", durationMs = 200_000L),
            ),
            startIndex = 0,
        )
        runCurrent()

        // Pause command -> publishes UpdatePlayingStatus(paused=true)
        socket.sentRequests.clear()
        socket.emit(YnisonV2Event.ForwardedPlayerCommand("c-pause", "", YnisonPlayerCommand.Pause))
        runCurrent()
        assertFalse(store.state.value.player.isPlaying)
        assertTrue(
            socket.sentRequests.any { req ->
                val upd = req as? YnisonV2Request.PlayerStateUpdate ?: return@any false
                val status = upd.command as? YnisonPlayerStateUpdateKind.UpdatePlayingStatus ?: return@any false
                status.status.paused
            },
        )

        // Seek command -> publishes UpdatePlayingStatus(progressMs=45_000)
        socket.sentRequests.clear()
        socket.emit(YnisonV2Event.ForwardedPlayerCommand("c-seek", "", YnisonPlayerCommand.Seek(45_000L)))
        runCurrent()
        assertTrue(
            socket.sentRequests.any { req ->
                val upd = req as? YnisonV2Request.PlayerStateUpdate ?: return@any false
                val status = upd.command as? YnisonPlayerStateUpdateKind.UpdatePlayingStatus ?: return@any false
                status.status.progressMs == 45_000L
            },
        )

        // Next command -> publishes UpdateState with index 1
        socket.sentRequests.clear()
        socket.emit(YnisonV2Event.ForwardedPlayerCommand("c-next", "", YnisonPlayerCommand.Next))
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertTrue(
            socket.sentRequests.any {
                it is YnisonV2Request.PlayerStateUpdate &&
                    it.command is YnisonPlayerStateUpdateKind.UpdateState
            },
        )

        // SetRepeatMode command -> publishes UpdateOptions(REPEAT_MODE_ONE)
        socket.sentRequests.clear()
        socket.emit(
            YnisonV2Event.ForwardedPlayerCommand(
                "c-repeat",
                "",
                YnisonPlayerCommand.SetRepeatMode(YnisonRepeatMode.REPEAT_MODE_ONE),
            ),
        )
        runCurrent()
        assertEquals(RepeatMode.One, store.state.value.player.repeatMode)
        assertTrue(
            socket.sentRequests.any { req ->
                val upd = req as? YnisonV2Request.PlayerStateUpdate ?: return@any false
                val opts = upd.command as? YnisonPlayerStateUpdateKind.UpdateOptions ?: return@any false
                opts.options.repeatMode == YnisonRepeatMode.REPEAT_MODE_ONE
            },
        )

        store.release()
    }

    @Test
    fun nextRecommendedPlayableIsNotDuplicatedInPlayableList() = runTest {
        val connector = FakeConnector()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = RecordingPlayReportingTransport(),
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val t1 = Track(id = "w1", title = "W1", durationMs = 180_000L)
        val t2 = Track(id = "w2", title = "W2", durationMs = 180_000L)
        val t3 = Track(id = "w3", title = "W3", durationMs = 180_000L)
        store.playQueueInternal(tracks = listOf(t1, t2), startIndex = 0, isWave = true)
        store.activeWaveSessionId = "sess-dup"
        store.waveController.pendingRemoteWaveRecommended = null
        runCurrent()

        // Without a pending remote recommendation outside the queue, nextRecommendedTrackForSync must be null
        assertEquals(null, store.waveController.nextRecommendedTrackForSync())

        // If pendingRemoteWaveRecommended is already in queue, still null
        store.waveController.pendingRemoteWaveRecommended = t2
        assertEquals(null, store.waveController.nextRecommendedTrackForSync())

        // If pendingRemoteWaveRecommended is NOT in queue, it is returned
        store.waveController.pendingRemoteWaveRecommended = t3
        assertEquals("w3", store.waveController.nextRecommendedTrackForSync()?.id)

        // YnisonQueueMapper also defensively guards against duplication
        val snap = store.cloudSyncController.buildLocalPlaybackSnapshot().copy(nextRecommendedTrack = t2)
        val mapped = com.yawave.app.network.ynison.YnisonQueueMapper.toYnisonState(snap)
        val waveQueue = assertIs<YnisonQueue.WaveQueue>(mapped.state.queue)
        assertEquals(null, waveQueue.waveEntity?.nextRecommendedPlayable)

        store.release()
    }

    @Test
    fun localCatalogPlayQueueFromRemoteControlModeDoesNotDropPlayStartedOrGetOverwritten() = runTest {
        val connector = FakeConnector()
        val reportingTransport = RecordingPlayReportingTransport()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = reportingTransport,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId

        // Start in remote-control mode
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1"),
                paused = false,
            ),
        )
        runCurrent()
        assertTrue(store.cloudSyncController.isRemoteControlling)

        // User starts local catalog queue while still passive
        val localTrack = Track(id = "local-99", title = "Local Track", durationMs = 180_000L)
        store.playQueue(tracks = listOf(localTrack), startIndex = 0)
        runCurrent()

        // Pending takeover suppresses remote-controlling state & allows PlayStarted
        assertFalse(store.cloudSyncController.isRemoteControlling)
        assertTrue(reportingTransport.reportedPlays.any { it.trackId == "local-99" && it.changeReason == null })

        // A passive remote FullState arriving before takeover completes must NOT overwrite local queue
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                paused = false,
            ),
        )
        runCurrent()
        assertEquals("local-99", store.state.value.player.currentTrack?.id)

        store.release()
    }

    @Test
    fun playReporterInterruptsBeforeHandoverFlushAndClearsOutboxOnLogout() = runTest {
        val connector = FakeConnector()
        val reportingTransport = RecordingPlayReportingTransport()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            playReportingTransport = reportingTransport,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(fullStateEvent(activeDeviceId = myId, myDeviceId = myId, trackIds = listOf("t1")))
        runCurrent()

        // Play locally so PlayReporter has an active play
        store.playQueue(
            tracks = listOf(Track(id = "t1", title = "Track One", durationMs = 180_000L)),
            startIndex = 0,
        )
        runCurrent()
        assertTrue(reportingTransport.reportedPlays.any { it.trackId == "t1" && it.changeReason == null })

        // Transfer playback to another device -> emits in_progress end event before suppressing
        store.cloudSyncController.transferPlaybackTo("dev-phone")
        runCurrent()
        assertTrue(
            reportingTransport.reportedPlays.any { it.trackId == "t1" && it.changeReason == "in_progress" },
            "Expected PlayEnded(in_progress) on handover, got ${reportingTransport.reportedPlays}",
        )
        assertTrue(store.cloudSyncController.playReporter.isSuppressed)

        // Logout clears outbox completely
        store.cloudSyncController.onAuthStateChanged(authenticated = false)
        runCurrent()
        assertEquals(0, store.cloudSyncController.playReporter.outbox.size)
        assertEquals(null, store.cloudSyncController.playReporter.snapshot())

        store.release()
    }

    @Test
    fun onLocalPlaybackInitiatedClearsSimultaneousPlayback() = runTest {
        val connector = FakeConnector()
        val api = testApi(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1"),
                paused = false,
            ),
        )
        runCurrent()
        assertTrue(store.cloudSyncController.isRemoteControlling)

        store.cloudSyncController.setSimultaneousPlayback(true)
        assertTrue(store.state.value.cloudSync.simultaneousPlaybackEnabled)

        store.cloudSyncController.onLocalPlaybackInitiated()
        assertFalse(store.state.value.cloudSync.simultaneousPlaybackEnabled)

        store.release()
    }

    @Test
    fun remoteProjectionReloadsLyricsWhenRemoteTrackChanges() = runTest {
        val connector = FakeConnector()
        val api = testApi(testScheduler) { path ->
            when (path) {
                "/tracks/t1/lyrics" -> HttpStatusCode.OK to
                    """{"result":{"downloadUrl":"https://cdn.test/lyrics/t1.lrc","major":{"prettyName":"Yandex"}}}"""
                "/lyrics/t1.lrc" -> HttpStatusCode.OK to "[00:01.00] First track lyric"
                "/tracks/t2/lyrics" -> HttpStatusCode.OK to
                    """{"result":{"downloadUrl":"https://cdn.test/lyrics/t2.lrc","major":{"prettyName":"Yandex"}}}"""
                "/lyrics/t2.lrc" -> HttpStatusCode.OK to "[00:01.00] Second track lyric"
                else -> null
            }
        }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = plusAccount(),
            ynisonConnector = connector,
            cloudSyncClockMs = { testScheduler.currentTime },
        )
        runCurrent()

        val socket = connector.sockets[0]
        val myId = store.cloudSyncController.myDeviceId
        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                currentIndex = 0,
                paused = false,
                revision = "rev-1",
                timestampMs = 1_000_000L,
            ),
        )
        runCurrent()
        assertEquals("t1", store.state.value.player.currentTrack?.id)
        assertEquals(
            "First track lyric",
            store.state.value.player.lyrics?.synced?.firstOrNull()?.text,
        )

        socket.emit(
            fullStateEvent(
                activeDeviceId = "remote-phone",
                myDeviceId = myId,
                trackIds = listOf("t1", "t2"),
                currentIndex = 1,
                paused = false,
                revision = "rev-2",
                timestampMs = 1_001_000L,
            ),
        )
        runCurrent()
        assertEquals("t2", store.state.value.player.currentTrack?.id)
        assertEquals(
            "Second track lyric",
            store.state.value.player.lyrics?.synced?.firstOrNull()?.text,
        )

        store.release()
    }
}
