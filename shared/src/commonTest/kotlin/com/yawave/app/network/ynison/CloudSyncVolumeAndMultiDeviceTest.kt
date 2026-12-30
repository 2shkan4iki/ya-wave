package com.yawave.app.network.ynison

import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SimultaneousDriftAction
import com.yawave.app.ui.state.computeSimultaneousDriftAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncVolumeAndMultiDeviceTest {

    private class FakeSocket : YnisonSocketConnection {
        private val _events = Channel<YnisonV2Event>(Channel.UNLIMITED)
        override val events: ReceiveChannel<YnisonV2Event> = _events
        val sent = mutableListOf<YnisonV2Request>()

        suspend fun emit(event: YnisonV2Event) {
            _events.send(event)
        }

        override suspend fun send(request: YnisonV2Request) {
            sent.add(request)
        }

        override suspend fun close(reason: String) {
            _events.close()
        }
    }

    private class FakeConnector : YnisonSocketConnector {
        val sockets = mutableListOf<FakeSocket>()
        override suspend fun connect(token: String, profile: YnisonDeviceProfile): ConnectedYnisonSocket {
            val socket = FakeSocket()
            sockets.add(socket)
            return ConnectedYnisonSocket(
                connection = socket,
                redirect = YnisonRedirectResponse(host = "ynison.test", redirectTicket = "t-1", sessionId = 1L),
            )
        }
    }

    private object NoopBridge : YnisonLocalPlayerBridge {
        override suspend fun onAdoptHandoverQueue(
            adopted: AdoptedRemoteQueue,
            positionMs: Long,
            durationMs: Long,
            paused: Boolean,
            speed: Double,
        ) = Unit
        override suspend fun onRemotePlay() = Unit
        override suspend fun onRemotePause() = Unit
        override suspend fun onLostActivityStopLocal() = Unit
        override suspend fun onRemoteSeek(positionMs: Long) = Unit
        override suspend fun onRemoteSetVolume(volume: Double) = Unit
        override suspend fun onRemoteSetSpeed(speed: Double) = Unit
        override suspend fun onRemoteSetRepeat(repeatMode: RepeatMode) = Unit
        override suspend fun onRemoteSetShuffle(enabled: Boolean) = Unit
        override suspend fun onRemoteNext() = Unit
        override suspend fun onRemotePrev(force: Boolean) = Unit
        override suspend fun onRemotePlayItem(fullIndex: Int) = Unit
        override suspend fun onRemoteAddTracks(
            tracks: List<YnisonTrackRef>,
            insertIndex: Int?,
            source: YnisonTrackSource,
        ) = Unit
        override suspend fun onRemoteMoveInQueue(fromFullIndex: Int, toFullIndex: Int) = Unit
        override suspend fun onRemoteRemoveFromQueue(fullIndices: List<Int>) = Unit
        override suspend fun onRemoteStartSource(
            request: YnisonPlaybackStartRequest,
            analytics: YnisonAnalyticsContext,
        ) = Unit
    }

    private fun device(id: String, volume: Double): YnisonDevice = YnisonDevice(
        info = YnisonDeviceInfo(
            deviceId = id,
            title = "Device $id",
            type = YnisonDeviceType.WEB_DESKTOP,
            appName = "YaWave",
            appVersion = "1.0.0",
        ),
        capabilities = YnisonDeviceCapabilities(canBePlayer = true, canBeRemoteController = true, canBeVolumeControlled = true),
        volume = volume,
        isOffline = false,
    )

    @Test
    fun setRemoteDeviceVolumeUpdatesOptimisticallyAndSuppressesStaleEchoes() = runTest {
        var nowMs = 10_000L
        val connector = FakeConnector()
        val engine = YnisonSessionEngine(
            scope = backgroundScope,
            connector = connector,
            bridge = NoopBridge,
            clockMs = { nowMs },
        )

        val myProfile = YnisonDeviceProfile(
            deviceId = "dev-me",
            title = "Me",
            type = YnisonDeviceType.WEB_DESKTOP,
            connectionType = YnisonConnectionType.STANDARD,
        )
        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { myProfile },
            initialLocalProvider = { null },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        val initialPlayerState = YnisonPlayerState(
            playingStatus = YnisonPlayingStatus(
                progressMs = 0L,
                durationMs = 180_000L,
                paused = false,
                playbackSpeed = 1.0,
            ),
            queue = YnisonQueue.WaveQueue(
                currentPlayableIndex = 0,
                livePlayableIndex = 1,
                playableList = listOf(YnisonTrackPlayable(YnisonTrackRef("t1", "alb-1"))),
                trackSources = listOf(
                    YnisonTrackSourceEntry(
                        key = 0,
                        source = YnisonTrackSource.PhonotekaSource(YnisonPhonotekaEntity.Album("alb-1")),
                    ),
                ),
            ),
        )
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r-full",
                fullState = YnisonFullState(
                    activeDeviceId = "dev-remote",
                    devices = listOf(device("dev-me", 0.8), device("dev-remote", 0.25)),
                    playerState = YnisonPlayerStateSnapshot(
                        state = initialPlayerState,
                        version = YnisonStateVersion(revision = "rev-1", actionTimestampMs = nowMs),
                    ),
                ),
                isHandover = false,
            ),
        )
        runCurrent()
        assertEquals(0.25, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)

        // Optimistically set remote volume to 0.75
        engine.setRemoteDeviceVolume("dev-remote", 0.75)
        assertEquals(0.75, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)
        assertTrue(socket.sent.any { it is YnisonV2Request.Volume && it.deviceId == "dev-remote" && it.volume == 0.75 })

        // Stale in-flight server echo (0.30) within REMOTE_VOLUME_HOLD_MS must NOT snap volume back
        nowMs += 400L
        socket.emit(YnisonV2Event.DeviceStatesUpdate(rid = "r-stale", devices = listOf(device("dev-remote", 0.30))))
        runCurrent()
        assertEquals(0.75, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)

        // Server confirmation within tolerance (0.74) clears pending and accepts server value
        nowMs += 300L
        socket.emit(YnisonV2Event.DeviceStatesUpdate(rid = "r-confirm", devices = listOf(device("dev-remote", 0.74))))
        runCurrent()
        assertEquals(0.74, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)

        // Subsequent remote change after confirmation is accepted immediately
        nowMs += 100L
        socket.emit(YnisonV2Event.DeviceStatesUpdate(rid = "r-next", devices = listOf(device("dev-remote", 0.50))))
        runCurrent()
        assertEquals(0.50, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)

        // Another optimistic set that never gets confirmed expires after REMOTE_VOLUME_HOLD_MS
        engine.setRemoteDeviceVolume("dev-remote", 0.90)
        assertEquals(0.90, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)
        nowMs += YnisonSessionEngine.REMOTE_VOLUME_HOLD_MS + 50L
        socket.emit(YnisonV2Event.DeviceStatesUpdate(rid = "r-expire", devices = listOf(device("dev-remote", 0.42))))
        runCurrent()
        assertEquals(0.42, engine.snapshot.value.devices.first { it.info.deviceId == "dev-remote" }.volume, 0.001)

        engine.stop()
    }

    @Test
    fun simultaneousDriftActionSelectsHoldNudgeOrSeek() {
        val hold = computeSimultaneousDriftAction(localPosSec = 10.05f, expectedSec = 10.0f, baseSpeed = 1.0f)
        assertIs<SimultaneousDriftAction.HoldRate>(hold)
        assertEquals(1.0f, hold.playbackRate, 0.001f)

        val nudgeUp = computeSimultaneousDriftAction(localPosSec = 9.70f, expectedSec = 10.0f, baseSpeed = 1.0f)
        assertIs<SimultaneousDriftAction.NudgeRate>(nudgeUp)
        assertEquals(1.03f, nudgeUp.playbackRate, 0.001f)

        val nudgeDown = computeSimultaneousDriftAction(localPosSec = 10.30f, expectedSec = 10.0f, baseSpeed = 1.0f)
        assertIs<SimultaneousDriftAction.NudgeRate>(nudgeDown)
        assertEquals(0.97f, nudgeDown.playbackRate, 0.001f)

        val seek = computeSimultaneousDriftAction(localPosSec = 8.50f, expectedSec = 10.0f, baseSpeed = 1.25f)
        assertIs<SimultaneousDriftAction.Seek>(seek)
        assertEquals(10.0f, seek.targetSec, 0.001f)
        assertEquals(1.25f, seek.resetSpeed, 0.001f)
    }

    @Test
    fun handleFullStateWithHandoverDuringPendingQueueEditDoesNotAdoptHandover() = runTest {
        var nowMs = 20_000L
        val connector = FakeConnector()
        var adoptCount = 0
        val countingBridge = object : YnisonLocalPlayerBridge by NoopBridge {
            override suspend fun onAdoptHandoverQueue(
                adopted: AdoptedRemoteQueue,
                positionMs: Long,
                durationMs: Long,
                paused: Boolean,
                speed: Double,
            ) {
                adoptCount++
            }
        }
        val engine = YnisonSessionEngine(
            scope = backgroundScope,
            connector = connector,
            bridge = countingBridge,
            clockMs = { nowMs },
        )

        val myProfile = YnisonDeviceProfile(
            deviceId = "dev-me",
            title = "Me",
            type = YnisonDeviceType.WEB_DESKTOP,
            connectionType = YnisonConnectionType.STANDARD,
        )
        engine.start(
            tokenProvider = { "tok" },
            profileProvider = { myProfile },
            initialLocalProvider = { null },
            initialVolumeProvider = { 0.8 },
        )
        runCurrent()

        val socket = connector.sockets.single()
        val initialPlayerState = YnisonPlayerState(
            playingStatus = YnisonPlayingStatus(
                progressMs = 0L,
                durationMs = 180_000L,
                paused = false,
                playbackSpeed = 1.0,
            ),
            queue = YnisonQueue.WaveQueue(
                currentPlayableIndex = 0,
                livePlayableIndex = 1,
                playableList = listOf(YnisonTrackPlayable(YnisonTrackRef("t1", "alb-1"))),
                trackSources = listOf(
                    YnisonTrackSourceEntry(
                        key = 0,
                        source = YnisonTrackSource.PhonotekaSource(YnisonPhonotekaEntity.Album("alb-1")),
                    ),
                ),
            ),
        )
        // Become active initially
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r-init",
                fullState = YnisonFullState(
                    activeDeviceId = "dev-me",
                    devices = listOf(device("dev-me", 0.8)),
                    playerState = YnisonPlayerStateSnapshot(
                        state = initialPlayerState,
                        version = YnisonStateVersion(revision = "rev-init", actionTimestampMs = nowMs),
                    ),
                ),
                isHandover = false,
            ),
        )
        runCurrent()
        assertTrue(engine.snapshot.value.isActive)
        val initialAdopts = adoptCount

        // Publish a local manual track change (marks pending queue edit in versionTracker)
        nowMs += 200L
        engine.publishLocalState(
            LocalPlaybackSnapshot(
                queue = listOf(
                    Track(id = "t1", title = "T1", artists = "A", albumId = "alb-1", durationMs = 180_000L),
                    Track(id = "t2", title = "T2", artists = "A", albumId = "alb-1", durationMs = 200_000L),
                ),
                index = 1,
                isPlaying = true,
                positionMs = 0L,
                durationMs = 200_000L,
            ),
        )
        runCurrent()

        // Server echoes FullState with isHandover = true and rewritten revision while pending queue edit is active
        nowMs += 150L
        socket.emit(
            YnisonV2Event.FullState(
                rid = "r-echo",
                fullState = YnisonFullState(
                    activeDeviceId = "dev-me",
                    devices = listOf(device("dev-me", 0.8)),
                    playerState = YnisonPlayerStateSnapshot(
                        state = initialPlayerState,
                        version = YnisonStateVersion(revision = "rev-server-rewritten", actionTimestampMs = nowMs + 10L),
                    ),
                ),
                isHandover = true,
            ),
        )
        runCurrent()
        assertEquals(initialAdopts, adoptCount)

        engine.stop()
    }

    @Test
    fun setDevForceHasPlusOverridesRuntimeTierAndClampsQualityWithoutPersisting() = runTest {
        var saveCount = 0
        var stored = PersistedSettings(audioQuality = 0)
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = stored
            override fun save(settings: PersistedSettings) {
                saveCount++
                stored = settings
            }
        }
        val api = YaMusicApi()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(plus = PlusInfo(hasPlus = true)),
            settingsStorage = storage,
            initialStatusVerified = true,
            enableCloudSync = false,
        )

        assertNull(store.state.value.devForceHasPlus)
        assertTrue(store.state.value.hasPlus)
        assertEquals(SubscriptionTier.Plus, store.state.value.subscriptionTier)
        assertEquals(0, store.state.value.audioQuality)

        val savesBefore = saveCount
        store.setDevForceHasPlus(false)
        assertEquals(false, store.state.value.devForceHasPlus)
        assertFalse(store.state.value.hasPlus)
        assertEquals(SubscriptionTier.Free, store.state.value.subscriptionTier)
        assertEquals(1, store.state.value.audioQuality)
        assertEquals(1, api.quality)
        assertEquals(savesBefore, saveCount)
        assertEquals(0, stored.audioQuality)

        // Background account status refresh must not clobber the active DevTools override
        store.updateAccountStatus(AccountStatusResult(plus = PlusInfo(hasPlus = true)), verified = true)
        assertEquals(false, store.state.value.devForceHasPlus)
        assertFalse(store.state.value.hasPlus)
        assertEquals(SubscriptionTier.Free, store.state.value.subscriptionTier)

        // Clearing override restores realSubscriptionTier
        store.setDevForceHasPlus(null)
        assertNull(store.state.value.devForceHasPlus)
        assertTrue(store.state.value.hasPlus)
        assertEquals(SubscriptionTier.Plus, store.state.value.subscriptionTier)
        assertEquals(savesBefore, saveCount)

        store.release()
    }
}
