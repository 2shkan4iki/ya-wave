package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WaveSettingGroup
import com.yawave.app.network.model.WaveSettingOption
import com.yawave.app.network.model.WheelItem
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.ui.HostApprovedGuestAction
import com.yawave.app.sync.ui.SyncRoomController
import com.yawave.app.ui.i18n.EnStrings
import com.yawave.app.ui.i18n.RuStrings
import com.yawave.app.ui.shell.computeTransitionStartFraction
import com.yawave.app.ui.shell.computeTransitionStartSec
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineRoomStoreIntegrationTest {

    private class FakeSettingsStorage(initial: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        var stored: PersistedSettings = initial
        override fun load(): PersistedSettings = stored
        override fun save(settings: PersistedSettings) {
            stored = settings
        }
    }

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
        private var nextInstanceId = 1L
        var loadCalls = 0
        var stopCalls = 0
        var setDjSettingsCalls = 0
        var emitLoadingOnLoad = false
        var loadDurationSec: Float = 180f
        var lastDjSettings: DjMixSettings? = null
        var lastDjMixEnabled: Boolean? = null

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadCalls++
            _state.value = AudioPlaybackState(
                playbackInstanceId = nextInstanceId++,
                status = when {
                    emitLoadingOnLoad -> PlaybackStatus.Loading
                    autoPlay -> PlaybackStatus.Playing
                    else -> PlaybackStatus.Paused
                },
                positionSec = 0f,
                durationSec = loadDurationSec,
                buffering = emitLoadingOnLoad,
            )
        }

        override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
            setDjSettingsCalls++
            lastDjSettings = settings
            lastDjMixEnabled = enabled
        }

        override fun play() {
            _state.value = _state.value.copy(status = PlaybackStatus.Playing)
        }

        override fun pause() {
            _state.value = _state.value.copy(status = PlaybackStatus.Paused)
        }

        override fun stop() {
            stopCalls++
            _state.value = AudioPlaybackState(
                playbackInstanceId = _state.value.playbackInstanceId,
                status = PlaybackStatus.Idle,
            )
        }

        override fun seekTo(positionSec: Float) {
            _state.value = _state.value.copy(positionSec = positionSec)
        }

        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}

        fun emitPosition(positionSec: Float) {
            _state.value = _state.value.copy(positionSec = positionSec)
        }
    }

    private fun mockApi(dispatcher: kotlinx.coroutines.CoroutineDispatcher): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                val path = request.url.encodedPath
                val content = when {
                    path.endsWith("/get-file-info") -> {
                        val trackId = request.url.parameters["trackId"] ?: "1"
                        """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.test/$trackId.mp3"}}}"""
                    }
                    path.endsWith("/rotor/session/new") -> {
                        """{"result":{"radioSessionId":"sess-1","batchId":"batch-1","sequence":[{"track":{"id":"101","title":"Wave 1","durationMs":180000,"artists":[{"id":"a1","name":"Artist 1"}]}},{"track":{"id":"102","title":"Wave 2","durationMs":190000,"artists":[{"id":"a2","name":"Artist 2"}]}}]}}"""
                    }
                    path.endsWith("/rotor/session/sess-1/tracks") -> {
                        """{"result":{"batchId":"batch-2","sequence":[{"track":{"id":"103","title":"Wave 3","durationMs":200000,"artists":[{"id":"a3","name":"Artist 3"}]}},{"track":{"id":"104","title":"Wave 4","durationMs":210000,"artists":[{"id":"a4","name":"Artist 4"}]}}]}}"""
                    }
                    else -> """{"result":{}}"""
                }
                respond(
                    content = content,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    private suspend fun TestScope.awaitUntil(
        timeoutMs: Long = 10_000L,
        onTimeout: () -> String = { "Timed out waiting for condition" },
        condition: () -> Boolean,
    ) {
        val deadline = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
        while (true) {
            runCurrent()
            if (condition()) return
            if (deadline.hasPassedNow()) {
                fail("Timed out after ${timeoutMs}ms: ${onTimeout()}")
            }
            withContext(Dispatchers.Default) { delay(15L) }
        }
    }

    private fun sampleTrack(id: String, title: String = "Track $id"): Track = Track(
        id = id,
        albumId = "alb-$id",
        title = title,
        artists = "Artist $id",
        albumTitle = "Album $id",
        durationMs = 180_000L,
        cover = "cover-$id",
        explicit = id == "2",
    )

    @Test
    fun offlineRoomSettingsUpdateStateSyncRoomControllerAndPersist() = runTest {
        val storage = FakeSettingsStorage()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            settingsStorage = storage,
        )
        try {
            assertFalse(store.state.value.offlineRoomEnabled)
            assertFalse(store.syncRoomController.state.value.featureEnabled)
            assertEquals(OfflineRoomTransportMode.WIFI, store.state.value.offlineRoomTransportMode)
            assertEquals(GuestPlaybackPermissions(), store.state.value.offlineRoomGuestPermissions)
            assertEquals(0L, store.state.value.offlineRoomBluetoothOffsetMs)

            store.setOfflineRoomEnabled(true)
            assertTrue(store.state.value.offlineRoomEnabled)
            assertTrue(store.syncRoomController.state.value.featureEnabled)
            assertTrue(storage.stored.offlineRoomEnabled)

            store.setOfflineRoomTransportMode(OfflineRoomTransportMode.BLE)
            assertEquals(OfflineRoomTransportMode.WIFI, store.state.value.offlineRoomTransportMode)
            assertEquals(OfflineRoomTransportMode.WIFI.name, storage.stored.offlineRoomTransportMode)

            store.setOfflineRoomPausePlayPermission(GuestPermissionMode.ALLOW)
            store.setOfflineRoomSeekPermission(GuestPermissionMode.DENY)
            store.setOfflineRoomSkipPermission(GuestPermissionMode.ALLOW)
            store.setOfflineRoomQueuePermission(GuestPermissionMode.DENY)

            val expectedPerms = GuestPlaybackPermissions(
                pausePlay = GuestPermissionMode.ALLOW,
                seek = GuestPermissionMode.DENY,
                skip = GuestPermissionMode.ALLOW,
                queue = GuestPermissionMode.DENY,
            )
            assertEquals(expectedPerms, store.state.value.offlineRoomGuestPermissions)
            assertEquals(expectedPerms, store.syncRoomController.state.value.effectiveGuestPermissions)
            assertEquals(expectedPerms, storage.stored.offlineRoomGuestPermissions)

            store.setOfflineRoomBluetoothOffsetMs(999L)
            assertEquals(300L, store.state.value.offlineRoomBluetoothOffsetMs)
            assertEquals(300L, store.syncRoomController.state.value.bluetoothLatencyOffsetMs)
            advanceTimeBy(300L)
            runCurrent()
            assertEquals(300L, storage.stored.offlineRoomBluetoothOffsetMs)

            store.setOfflineRoomBluetoothOffsetMs(-550L)
            assertEquals(-300L, store.state.value.offlineRoomBluetoothOffsetMs)
            assertEquals(-300L, store.syncRoomController.state.value.bluetoothLatencyOffsetMs)
            advanceTimeBy(300L)
            runCurrent()
            assertEquals(-300L, storage.stored.offlineRoomBluetoothOffsetMs)

            val rehydrated = AppStore(
                api = mockApi(dispatcher),
                scope = backgroundScope,
                settingsStorage = storage,
            )
            try {
                assertTrue(rehydrated.state.value.offlineRoomEnabled)
                assertTrue(rehydrated.syncRoomController.state.value.featureEnabled)
                assertEquals(expectedPerms, rehydrated.state.value.offlineRoomGuestPermissions)
                assertEquals(expectedPerms, rehydrated.syncRoomController.state.value.effectiveGuestPermissions)
                assertEquals(-300L, rehydrated.state.value.offlineRoomBluetoothOffsetMs)
                assertEquals(-300L, rehydrated.syncRoomController.state.value.bluetoothLatencyOffsetMs)

                rehydrated.setOfflineRoomEnabled(false)
                assertFalse(rehydrated.state.value.offlineRoomEnabled)
                assertFalse(rehydrated.syncRoomController.state.value.featureEnabled)
                assertFalse(storage.stored.offlineRoomEnabled)
            } finally {
                rehydrated.release()
            }
        } finally {
            store.release()
        }
    }

    @Test
    fun guestRequestedTrackAndActionDescriptionFormattingWorkAcrossLocales() {
        val track = Track(
            id = "42",
            albumId = "alb-42",
            title = "Night Drive",
            artists = "",
            artistList = listOf(Named("a1", "Alpha"), Named("a2", "Beta")),
            albumTitle = "Midnight",
            durationMs = 215_000L,
            cover = "https://example.com/42.jpg",
            explicit = true,
        )
        val req = track.toGuestRequestedTrack()
        assertEquals("42", req.trackId)
        assertEquals("Night Drive", req.title)
        assertEquals("Alpha, Beta", req.artists)
        assertEquals("alb-42", req.albumId)
        assertEquals("Midnight", req.albumTitle)
        assertEquals(215_000L, req.durationMs)
        assertEquals("https://example.com/42.jpg", req.cover)
        assertTrue(req.explicit)

        assertEquals("00:00", formatGuestPositionMmSs(-500L))
        assertEquals("01:23", formatGuestPositionMmSs(83_000L))

        assertEquals(
            "${EnStrings.guestActionLabelSeek} (01:23)",
            formatGuestActionDescription(EnStrings, GuestActionKind.SEEK, targetPositionMs = 83_000L),
        )
        assertEquals(
            "${RuStrings.guestActionLabelPlayNext} — Night Drive",
            formatGuestActionDescription(RuStrings, GuestActionKind.PLAY_NEXT, targetTrackTitle = "Night Drive"),
        )
        assertEquals(
            EnStrings.guestActionLabelSkipNext,
            formatGuestActionDescription(EnStrings, GuestActionKind.SKIP_NEXT),
        )
    }

    @Test
    fun startOfflineRoomFromShareRespectsFeatureToggleAndUpdatesQueueAndRoute() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
        )
        try {
            val t1 = sampleTrack("1", "First")
            store.openModal(ActiveModal.TrackShareMenu(t1))
            store.setFullscreen(true)

            // Disabled by default -> no-op
            store.startOfflineRoomFromShare(t1)
            assertEquals(AppRoute.Wave, store.state.value.route)
            assertTrue(store.state.value.player.queue.isEmpty())
            assertNotNull(store.state.value.activeModal)
            assertTrue(store.state.value.player.fullscreenOpen)

            store.setOfflineRoomEnabled(true)
            store.startOfflineRoomFromShare(t1)
            runCurrent()

            assertNull(store.state.value.activeModal)
            assertFalse(store.state.value.player.fullscreenOpen)
            assertEquals(AppRoute.SyncRoom, store.state.value.route)
            assertEquals(listOf("1"), store.state.value.player.queue.map { it.id })
            assertEquals(0, store.state.value.player.index)
            assertNull(store.state.value.toast)

            val t2 = sampleTrack("2", "Second")
            store.setManualOfflineMode(true)
            store.startOfflineRoomFromShare(t2)
            assertEquals(store.strings.offlineRoomTrackNotDownloadedToast, store.state.value.toast)
            runCurrent()
        } finally {
            store.release()
        }
    }

    @Test
    fun hostExecutorHandlesPlaybackQueueAndOfflineUnavailability() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialNetworkAvailable = true,
        )
        try {
            val t1 = sampleTrack("1", "One")
            val t2 = sampleTrack("2", "Two")
            val t3 = sampleTrack("3", "Three")
            store.playQueue(listOf(t1, t2, t3), startIndex = 0)
            runCurrent()

            val executor = assertNotNull(store.syncRoomController.onExecuteHostGuestAction)

            // Seek
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r1",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.SEEK,
                        targetPositionMs = 45_000L,
                    ),
                ),
            )
            assertEquals(45f, store.state.value.player.positionSec)

            // Pause & Play
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r2",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.PAUSE,
                    ),
                ),
            )
            assertFalse(store.state.value.player.isPlaying)
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r3",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.PLAY,
                    ),
                ),
            )
            assertTrue(store.state.value.player.isPlaying)

            // Select queue index by targetTrack.trackId
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r4",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.SELECT_QUEUE_INDEX,
                        targetQueueIndex = 2,
                        targetTrack = GuestRequestedTrack(trackId = "3", title = "Three", artists = "Artist 3"),
                    ),
                ),
            )
            assertEquals("3", store.state.value.player.currentTrack?.id)

            // Select queue index targeting the already-current playing track must NOT pause playback
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r4b",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.SELECT_QUEUE_INDEX,
                        targetQueueIndex = 0,
                        targetTrack = GuestRequestedTrack(trackId = "3", title = "Three", artists = "Artist 3"),
                    ),
                ),
            )
            assertEquals("3", store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)

            // Select queue index targeting the already-current paused track resumes playback
            store.pause()
            assertFalse(store.state.value.player.isPlaying)
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r4c",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.SELECT_QUEUE_INDEX,
                        targetQueueIndex = 0,
                        targetTrack = GuestRequestedTrack(trackId = "3", title = "Three", artists = "Artist 3"),
                    ),
                ),
            )
            assertEquals("3", store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)

            // Play next & append queue
            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r5",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.APPEND_QUEUE,
                        targetTrack = GuestRequestedTrack(trackId = "4", title = "Four", artists = "Artist 4"),
                    ),
                ),
            )
            assertEquals("4", store.state.value.player.queue.last().id)

            assertNull(
                executor(
                    HostApprovedGuestAction(
                        requestId = "r6",
                        senderPeerId = "g1",
                        requesterName = "Guest",
                        action = GuestActionKind.PLAY_TRACK,
                        targetTrack = GuestRequestedTrack(trackId = "5", title = "Five", artists = "Artist 5"),
                    ),
                ),
            )
            assertEquals("5", store.state.value.player.currentTrack?.id)
            assertEquals("4", store.state.value.player.queue.last().id)

            // When offline without local file, PLAY_TRACK returns non-null reason
            store.setManualOfflineMode(true)
            val err = executor(
                HostApprovedGuestAction(
                    requestId = "r7",
                    senderPeerId = "g1",
                    requesterName = "Guest",
                    action = GuestActionKind.PLAY_TRACK,
                    targetTrack = GuestRequestedTrack(trackId = "6", title = "Six", artists = "Artist 6"),
                ),
            )
            assertNotNull(err)
            assertEquals("5", store.state.value.player.currentTrack?.id)
        } finally {
            store.release()
        }
    }

    @Test
    fun hostDjSettingsSyncToSyncRoomController() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = false,
                crossfadeSecs = 5,
            ),
        )
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = storage,
            initialNetworkAvailable = true,
        )
        try {
            store.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                store.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && it.transportKind != null
                }
            }
            assertEquals(
                SyncRoomDjSettings(
                    djMix = false,
                    djSettings = DjMixSettings().sanitized(),
                    crossfade = false,
                    crossfadeSecs = 5,
                ),
                store.syncRoomController.state.value.activeRoomDjSettings,
            )

            store.setDjMix(true)
            store.updateDjSettings { it.copy(durationSec = 10f) }
            store.setCrossfadeSecs(7)
            runCurrent()

            assertEquals(
                SyncRoomDjSettings(
                    djMix = true,
                    djSettings = store.state.value.djSettings.sanitized(),
                    crossfade = false,
                    crossfadeSecs = 7,
                ),
                store.syncRoomController.state.value.activeRoomDjSettings,
            )

            store.setCrossfade(true)
            runCurrent()
            assertEquals(
                SyncRoomDjSettings(
                    djMix = false,
                    djSettings = store.state.value.djSettings.sanitized(),
                    crossfade = true,
                    crossfadeSecs = 7,
                ),
                store.syncRoomController.state.value.activeRoomDjSettings,
            )
        } finally {
            store.release()
        }
    }

    @Test
    fun guestAppliesHostDjSettingsWithoutPersistingAndRestoresOnLeave() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestInitialDj = DjMixSettings(durationSec = 6f).sanitized()
        val guestStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = true,
                crossfadeSecs = 3,
                djSettings = guestInitialDj,
            ),
        )
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = true,
                crossfade = false,
                crossfadeSecs = 8,
                djSettings = DjMixSettings(durationSec = 11f).sanitized(),
            ),
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)

            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.GUEST && it.activeRoomDjSettings?.djMix == true
                } && guestStore.state.value.djMix
            }

            assertTrue(guestStore.state.value.djMix)
            assertEquals(11f, guestStore.state.value.djSettings.durationSec)
            assertFalse(guestStore.state.value.crossfade)
            assertEquals(8, guestStore.state.value.crossfadeSecs)
            assertEquals(true, guestPlayer.lastDjMixEnabled)
            assertEquals(11f, guestPlayer.lastDjSettings?.durationSec)

            // Persisting settings while in guest role must NOT overwrite guest's own settings on disk
            guestStore.persistSettingsNow()
            assertFalse(guestStorage.stored.djMix)
            assertTrue(guestStorage.stored.crossfade)
            assertEquals(3, guestStorage.stored.crossfadeSecs)
            assertEquals(guestInitialDj, guestStorage.stored.djSettings)

            // Leaving the room restores guest's own DJ settings immediately
            guestStore.syncRoomController.leaveRoom()
            awaitUntil {
                runCurrent()
                !guestStore.syncRoomController.state.value.isActive && !guestStore.state.value.djMix
            }
            assertFalse(guestStore.state.value.djMix)
            assertTrue(guestStore.state.value.crossfade)
            assertEquals(3, guestStore.state.value.crossfadeSecs)
            assertEquals(guestInitialDj, guestStore.state.value.djSettings)
            assertEquals(false, guestPlayer.lastDjMixEnabled)
            assertEquals(guestInitialDj, guestPlayer.lastDjSettings)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun hostAttachesCurrentlyPlayingOnlineWaveTrackWithoutInterruptingPlayback() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hostPlayer = FakeAudioPlayer()
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            initialNetworkAvailable = true,
        )
        try {
            store.setOfflineRoomEnabled(true)
            store.playWave()
            awaitUntil(
                onTimeout = {
                    val st = store.state.value
                    "isWave=${st.player.isWaveQueue}, track=${st.player.currentTrack?.id}, " +
                        "loadCalls=${hostPlayer.loadCalls}, waveErr=${st.wave.error}, toast=${st.toast}"
                },
            ) {
                store.state.value.player.isWaveQueue &&
                    store.state.value.player.currentTrack?.id == "101" &&
                    hostPlayer.loadCalls == 1
            }

            // Simulate ongoing playback at 25s before creating the room
            hostPlayer.emitPosition(25f)
            runCurrent()
            assertEquals(25f, store.playbackPositionSec.value)
            val loadCallsBeforeRoom = hostPlayer.loadCalls
            val stopCallsBeforeRoom = hostPlayer.stopCalls

            store.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                store.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.HOST &&
                        it.transportKind != null &&
                        it.currentTrack?.trackId == "101"
                }
            }

            // Attaching an already-playing online Wave track must not reload or stop Host's player
            assertEquals(loadCallsBeforeRoom, hostPlayer.loadCalls)
            assertEquals(stopCallsBeforeRoom, hostPlayer.stopCalls)
            assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)

            // Position ticks from the host's playing Wave track must continue updating AppStore
            hostPlayer.emitPosition(30f)
            runCurrent()
            assertEquals(30f, store.playbackPositionSec.value)

            // Fetching more Wave tracks syncs updated queue to room
            store.maybeFetchMoreWaveTracks()
            awaitUntil {
                runCurrent()
                store.syncRoomController.queueState.value.upcomingTracks.any { it.trackId == "103" }
            }
            assertEquals(
                listOf("102", "103", "104"),
                store.syncRoomController.queueState.value.upcomingTracks.map { it.trackId },
            )
        } finally {
            store.release()
        }
    }

    @Test
    fun guestEditingDjAndCrossfadeSettingsUpdatesPersonalSettingsWithoutClobberingActiveRoom() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestInitialDj = DjMixSettings(durationSec = 6f).sanitized()
        val guestStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = false,
                crossfadeSecs = 3,
                djSettings = guestInitialDj,
            ),
        )
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = true,
                crossfade = false,
                crossfadeSecs = 8,
                djSettings = DjMixSettings(durationSec = 11f).sanitized(),
            ),
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)

            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.GUEST && it.activeRoomDjSettings?.djMix == true
                } && guestStore.state.value.djMix
            }

            val djCallsWhileInRoom = guestPlayer.setDjSettingsCalls

            // Edit personal DJ & crossfade settings while guest has active Host DJ override
            guestStore.setCrossfade(true)
            guestStore.setCrossfadeSecs(9)
            guestStore.updateDjSettings { it.copy(durationSec = 4f) }
            runCurrent()

            // Active room DJ state & audioPlayer must remain untouched with Host's settings
            assertTrue(guestStore.state.value.djMix)
            assertFalse(guestStore.state.value.crossfade)
            assertEquals(8, guestStore.state.value.crossfadeSecs)
            assertEquals(11f, guestStore.state.value.djSettings.durationSec)
            assertEquals(djCallsWhileInRoom, guestPlayer.setDjSettingsCalls)
            assertEquals(true, guestPlayer.lastDjMixEnabled)
            assertEquals(11f, guestPlayer.lastDjSettings?.durationSec)

            // Persisted personal settings reflect the guest's edits
            assertFalse(guestStorage.stored.djMix)
            assertTrue(guestStorage.stored.crossfade)
            assertEquals(9, guestStorage.stored.crossfadeSecs)
            assertEquals(4f, guestStorage.stored.djSettings.durationSec)

            // Leaving the room restores the updated personal DJ settings
            guestStore.syncRoomController.leaveRoom()
            awaitUntil {
                runCurrent()
                !guestStore.syncRoomController.state.value.isActive && !guestStore.state.value.djMix
            }
            assertFalse(guestStore.state.value.djMix)
            assertTrue(guestStore.state.value.crossfade)
            assertEquals(9, guestStore.state.value.crossfadeSecs)
            assertEquals(4f, guestStore.state.value.djSettings.durationSec)
            assertEquals(false, guestPlayer.lastDjMixEnabled)
            assertEquals(4f, guestPlayer.lastDjSettings?.durationSec)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun directGuestToHostTransitionRestoresLocalDjSettingsBeforeSyncingNewHostRoom() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestInitialDj = DjMixSettings(durationSec = 5f).sanitized()
        val guestStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = true,
                crossfadeSecs = 4,
                djSettings = guestInitialDj,
            ),
        )
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = true,
                crossfade = false,
                crossfadeSecs = 9,
                djSettings = DjMixSettings(durationSec = 12f).sanitized(),
            ),
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)

            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.GUEST && it.activeRoomDjSettings?.djMix == true
                } && guestStore.state.value.djMix
            }

            // Direct Guest -> Host transition without leaving first
            guestStore.startOfflineRoomFromShare(sampleTrack("77", "Host Track"))
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.HOST &&
                        it.transportKind != null &&
                        it.activeRoomDjSettings != null
                }
            }

            val expectedLocalDj = SyncRoomDjSettings(
                djMix = false,
                djSettings = guestInitialDj,
                crossfade = true,
                crossfadeSecs = 4,
            )
            assertFalse(guestStore.state.value.djMix)
            assertTrue(guestStore.state.value.crossfade)
            assertEquals(4, guestStore.state.value.crossfadeSecs)
            assertEquals(guestInitialDj, guestStore.state.value.djSettings)
            assertEquals(expectedLocalDj, guestStore.syncRoomController.state.value.activeRoomDjSettings)
            assertEquals(SyncTransitionMode.CROSSFADE, guestStore.syncRoomController.queueState.value.transitionMode)
            assertEquals(4_000L, guestStore.syncRoomController.queueState.value.crossfadeDurationMs)
            assertEquals(false, guestPlayer.lastDjMixEnabled)
            assertEquals(guestInitialDj, guestPlayer.lastDjSettings)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun prepareCurrentTrackForHostRoomAttachesDuringPlaybackStatusLoadingWithoutReload() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hostPlayer = FakeAudioPlayer().apply {
            emitLoadingOnLoad = true
        }
        val store = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            initialNetworkAvailable = true,
        )
        try {
            store.setOfflineRoomEnabled(true)
            store.playQueue(listOf(sampleTrack("1", "Loading Track")), startIndex = 0)
            awaitUntil {
                runCurrent()
                hostPlayer.loadCalls == 1 && hostPlayer.state.value.status == PlaybackStatus.Loading
            }
            val stopCallsBeforeRoom = hostPlayer.stopCalls

            store.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                store.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.HOST &&
                        it.transportKind != null &&
                        it.currentTrack?.trackId == "1"
                }
            }

            assertEquals(1, hostPlayer.loadCalls)
            assertEquals(stopCallsBeforeRoom, hostPlayer.stopCalls)
            assertEquals(PlaybackStatus.Loading, hostPlayer.state.value.status)
        } finally {
            store.release()
        }
    }

    @Test
    fun guestInV1RoomWithoutDjSyncDoesNotOverrideLocalDjSettings() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestInitialDj = DjMixSettings(durationSec = 6f).sanitized()
        val guestStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = true,
                crossfadeSecs = 3,
                djSettings = guestInitialDj,
            ),
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val v1HostController = SyncRoomController(
            audioPlayer = hostPlayer,
            parentScope = backgroundScope,
            accountUidProvider = { "v1-host" },
            initialFeatureEnabled = true,
            initialDjSettings = SyncRoomDjSettings(
                djMix = true,
                djSettings = DjMixSettings(durationSec = 11f).sanitized(),
                crossfade = false,
                crossfadeSecs = 8,
            ),
            localCapabilities = OfflineRoomVersion.legacyPreVersioningCapabilities(),
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        val djCallsBeforeJoin = guestPlayer.setDjSettingsCalls
        try {
            v1HostController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                v1HostController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(v1HostController.state.value.inviteUri!!)
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.GUEST &&
                        it.connectedPeers >= 1 &&
                        it.compatibility.status == RoomCompatibilityStatus.COMPATIBILITY_MODE
                }
            }

            v1HostController.setHostDjSettings(
                SyncRoomDjSettings(
                    djMix = true,
                    djSettings = DjMixSettings(durationSec = 12f).sanitized(),
                    crossfade = false,
                    crossfadeSecs = 9,
                ),
            )
            runCurrent()

            assertFalse(guestStore.syncRoomController.state.value.compatibility.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
            assertFalse(guestStore.state.value.djMix)
            assertTrue(guestStore.state.value.crossfade)
            assertEquals(3, guestStore.state.value.crossfadeSecs)
            assertEquals(guestInitialDj, guestStore.state.value.djSettings)
            assertEquals(djCallsBeforeJoin, guestPlayer.setDjSettingsCalls)
        } finally {
            guestStore.release()
            v1HostController.release()
        }
    }

    @Test
    fun guestRestoresLocalDjSettingsImmediatelyWhenRoomDowngradesToV1() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestInitialDj = DjMixSettings(durationSec = 6f).sanitized()
        val guestStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = false,
                crossfade = true,
                crossfadeSecs = 3,
                djSettings = guestInitialDj,
            ),
        )
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = true,
                crossfade = false,
                crossfadeSecs = 8,
                djSettings = DjMixSettings(durationSec = 11f).sanitized(),
            ),
        )
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        val v1PeerController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "v1-peer" },
            initialFeatureEnabled = true,
            localCapabilities = OfflineRoomVersion.legacyPreVersioningCapabilities(),
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.GUEST &&
                        it.compatibility.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) &&
                        it.activeRoomDjSettings?.djMix == true
                } && guestStore.state.value.djMix
            }

            // A v1 peer joins -> room downgrades to v1 and removes ROOM_DJ_SETTINGS_SYNC
            v1PeerController.joinByInviteUri(inviteUri)
            awaitUntil {
                runCurrent()
                !guestStore.syncRoomController.state.value.compatibility.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC) &&
                    !guestStore.state.value.djMix
            }

            assertTrue(guestStore.syncRoomController.state.value.isActive)
            assertEquals(1, guestStore.syncRoomController.state.value.compatibility.effectiveVersion)
            assertEquals(
                RoomCompatibilityStatus.COMPATIBILITY_MODE,
                guestStore.syncRoomController.state.value.compatibility.status,
            )
            assertFalse(guestStore.state.value.djMix)
            assertTrue(guestStore.state.value.crossfade)
            assertEquals(3, guestStore.state.value.crossfadeSecs)
            assertEquals(guestInitialDj, guestStore.state.value.djSettings)
            assertEquals(false, guestPlayer.lastDjMixEnabled)
            assertEquals(guestInitialDj, guestPlayer.lastDjSettings)
        } finally {
            v1PeerController.release()
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun guestPlaybackInterceptionShowsUnsupportedToastWhenGuestActionsUnsupported() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val restrictedHostController = SyncRoomController(
            audioPlayer = FakeAudioPlayer(),
            parentScope = backgroundScope,
            accountUidProvider = { "host-no-guest-actions" },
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
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        val approvedActions = mutableListOf<HostApprovedGuestAction>()
        val hostJob = backgroundScope.launch {
            restrictedHostController.hostApprovedActions.collect { approvedActions += it }
        }
        try {
            restrictedHostController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                restrictedHostController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(restrictedHostController.state.value.inviteUri!!)
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive &&
                        it.role == SyncRole.GUEST &&
                        it.connectedPeers >= 1 &&
                        !it.compatibility.supports(OfflineRoomFeature.GUEST_ACTIONS)
                }
            }

            guestStore.togglePlayPause()
            runCurrent()

            assertEquals(guestStore.strings.offlineRoomGuestActionsUnsupportedToast, guestStore.state.value.toast)
            assertTrue(restrictedHostController.pendingHostRequests.value.isEmpty())
            assertTrue(approvedActions.isEmpty())
        } finally {
            hostJob.cancel()
            guestStore.release()
            restrictedHostController.release()
        }
    }

    @Test
    fun guestBlocksWaveCustomizationMutationsAndWaveTuneModal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hostStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            val initialGroups = listOf(
                WaveSettingGroup(
                    name = "Mood",
                    options = listOf(
                        WaveSettingOption(name = "Happy", seed = "mood:happy"),
                        WaveSettingOption(name = "Sad", seed = "mood:sad"),
                    ),
                ),
            )
            guestStore._state.update {
                it.copy(
                    wave = it.wave.copy(
                        wheel = listOf(
                            WheelItem(name = "My Wave", seeds = listOf("user:onyourwave")),
                            WheelItem(name = "Energy", seeds = listOf("mood:energy")),
                        ),
                        selectedWheelIndex = 0,
                        settingGroups = initialGroups,
                        selectedSettings = setOf("mood:happy"),
                    ),
                    activeModal = ActiveModal.WaveTune,
                )
            }

            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(hostStore.syncRoomController.state.value.inviteUri!!)
            awaitUntil {
                runCurrent()
                guestStore.state.value.isSyncRoomGuest
            }

            assertTrue(guestStore.state.value.isSyncRoomGuest)
            assertNull(guestStore.state.value.activeModal)

            guestStore.selectWheelItem(1)
            assertEquals(0, guestStore.state.value.wave.selectedWheelIndex)
            assertEquals(guestStore.strings.guestPlaybackControlledByHost, guestStore.state.value.toast)

            guestStore.selectWaveSettingOption(0, 1)
            assertEquals(setOf("mood:happy"), guestStore.state.value.wave.selectedSettings)

            guestStore.toggleWaveSetting("mood:sad")
            assertEquals(setOf("mood:happy"), guestStore.state.value.wave.selectedSettings)

            guestStore.clearWaveSettings()
            assertEquals(setOf("mood:happy"), guestStore.state.value.wave.selectedSettings)

            guestStore.loadWaveSettings()
            assertFalse(guestStore.state.value.wave.settingsLoading)

            guestStore.openModal(ActiveModal.WaveTune)
            assertNull(guestStore.state.value.activeModal)

            guestStore.syncRoomController.leaveRoom()
            awaitUntil {
                runCurrent()
                !guestStore.state.value.isSyncRoomGuest
            }

            guestStore.selectWheelItem(1)
            assertEquals(1, guestStore.state.value.wave.selectedWheelIndex)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun hostTransitionStartSecAndIsWaveQueueSyncToGuestInDjV2AutoMode() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val djV2Auto = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Auto,
            durationSec = 10f,
            minTrackLengthSec = 45,
        ).sanitized()
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                djMix = true,
                crossfade = false,
                djSettings = djV2Auto,
            ),
        )
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            hostStore.playWave()
            awaitUntil {
                runCurrent()
                hostStore.state.value.player.isWaveQueue &&
                    hostStore.state.value.player.currentTrack?.id == "101" &&
                    hostStore.state.value.activeDjPlan != null
            }

            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(hostStore.syncRoomController.state.value.inviteUri!!)
            awaitUntil {
                runCurrent()
                val st = guestStore.state.value
                st.isSyncRoomGuest &&
                    st.player.isWaveQueue &&
                    st.djMix &&
                    st.syncRoomTransitionStartSec != null &&
                    st.player.currentTrack?.id == "101"
            }

            val hostStartSec = assertNotNull(computeTransitionStartSec(hostStore.state.value))
            val guestStartSec = assertNotNull(guestStore.state.value.syncRoomTransitionStartSec)
            assertEquals(hostStartSec, guestStartSec, 0.01f)

            val hostFrac = assertNotNull(computeTransitionStartFraction(hostStore.state.value))
            val guestFrac = assertNotNull(computeTransitionStartFraction(guestStore.state.value))
            assertEquals(hostFrac, guestFrac, 0.001f)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun guestStartsActiveMixVisualOnHostTransitionAndClearsOnLeave() = runTest {
        val runtimeJob = SupervisorJob()
        val runtimeScope = CoroutineScope(runtimeJob + Dispatchers.Default)
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                crossfade = true,
                crossfadeSecs = 6,
                djMix = false,
            ),
        )
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            val c1 = RgbColor(200, 50, 80)
            val c2 = RgbColor(30, 140, 220)
            val t1 = sampleTrack("1", "First").copy(color = c1)
            val t2 = sampleTrack("2", "Second").copy(color = c2)

            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil(onTimeout = { "host start: ${hostStore.syncRoomController.state.value}" }) {
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(hostStore.syncRoomController.state.value.inviteUri!!)
            awaitUntil(onTimeout = {
                "guest join: isGuest=${guestStore.state.value.isSyncRoomGuest}, sync=${guestStore.syncRoomController.state.value}"
            }) {
                guestStore.state.value.isSyncRoomGuest &&
                    guestStore.syncRoomController.state.value.let {
                        it.connectedPeers >= 1 &&
                            it.compatibility.status == RoomCompatibilityStatus.FULL_MATCH &&
                            it.activeRoomDjSettings != null
                    }
            }

            hostStore.playQueue(listOf(t1, t2), startIndex = 0)
            awaitUntil(onTimeout = {
                "playQueue: hostPlay=${hostStore.state.value.player.isPlaying}, hostDur=${hostStore.state.value.player.durationSec}, guestSyncPlay=${guestStore.syncRoomController.state.value.isPlaying}, guestPhase=${guestStore.syncRoomController.state.value.phase}, guestErr=${guestStore.syncRoomController.state.value.errorMessage}, guestCur=${guestStore.state.value.player.currentTrack}, qSize=${guestStore.state.value.player.queue.size}"
            }) {
                hostStore.state.value.player.isPlaying &&
                    hostStore.state.value.player.durationSec > 0f &&
                    guestStore.syncRoomController.state.value.isPlaying &&
                    guestStore.state.value.player.currentTrack?.id == "1" &&
                    guestStore.state.value.player.queue.size == 2 &&
                    guestStore.state.value.player.currentTrack?.color == c1
            }

            // Advance host past transition threshold (180 - 6 = 174s) to trigger crossfade to t2
            hostPlayer.emitPosition(175f)
            awaitUntil(onTimeout = {
                "crossfade: hostCur=${hostStore.state.value.player.currentTrack?.id}, guestCur=${guestStore.state.value.player.currentTrack?.id}, guestIsGuest=${guestStore.state.value.isSyncRoomGuest}, guestMixAnim=${guestStore.state.value.mixTransitionAnimation}, guestMix=${guestStore.state.value.activeMixVisual}, guestEvt=${guestStore.syncRoomController.state.value.activeTransitionEvent}, guestPhase=${guestStore.syncRoomController.state.value.phase}"
            }) {
                guestStore.state.value.activeMixVisual != null
            }

            val mix = assertNotNull(guestStore.state.value.activeMixVisual)
            assertEquals(c1, mix.outgoingColor)
            assertEquals(c2, mix.incomingColor)
            assertEquals(6_000L, mix.durationMs)
            assertFalse(mix.isDjMix)
            assertFalse(mix.isLeadIn)

            guestStore.syncRoomController.leaveRoom()
            awaitUntil {
                !guestStore.state.value.isSyncRoomGuest
            }
            assertNull(guestStore.state.value.activeMixVisual)
            assertNull(guestStore.state.value.syncRoomTransitionStartSec)
            assertFalse(guestStore.state.value.player.isWaveQueue)
        } finally {
            guestStore.release()
            hostStore.release()
            runtimeJob.cancel()
        }
    }

    @Test
    fun guestProjectsRoomTrackDurationAndResetsDurationOnLeave() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hostStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostPlayer = FakeAudioPlayer().apply { loadDurationSec = 240f }
        val guestPlayer = FakeAudioPlayer().apply { loadDurationSec = 240f }
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            // Seed stale local track (95s) on guest before joining the room.
            guestStore._state.update {
                it.copy(
                    player = it.player.copy(
                        queue = listOf(sampleTrack("local-stale", "Local Stale").copy(durationMs = 95_000L)),
                        index = 0,
                    ),
                )
            }
            assertEquals(95f, guestStore.state.value.player.durationSec, 0.01f)

            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(hostStore.syncRoomController.state.value.inviteUri!!)
            awaitUntil {
                runCurrent()
                guestStore.state.value.isSyncRoomGuest &&
                    guestStore.syncRoomController.state.value.connectedPeers >= 1
            }

            val t1 = sampleTrack("1", "Long Track").copy(durationMs = 240_000L)
            hostStore.playQueue(listOf(t1), startIndex = 0)
            awaitUntil {
                advanceTimeBy(50L)
                runCurrent()
                guestStore.state.value.player.currentTrack?.id == "1" &&
                    kotlin.math.abs(guestStore.state.value.player.durationSec - 240f) < 0.25f
            }
            assertEquals(240f, guestStore.state.value.player.durationSec, 0.25f)

            guestStore.syncRoomController.leaveRoom()
            awaitUntil {
                runCurrent()
                !guestStore.state.value.isSyncRoomGuest
            }
            assertEquals(0f, guestStore.state.value.player.durationSec, 0.01f)
            assertFalse(guestStore.state.value.syncRoomTransitionStartAuthoritative)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun guestClearsActiveMixVisualWhenHostPausesOrSkipsMidTransition() = runTest {
        val runtimeJob = SupervisorJob()
        val runtimeScope = CoroutineScope(runtimeJob + Dispatchers.Default)
        val hostStorage = FakeSettingsStorage(
            PersistedSettings(
                offlineRoomEnabled = true,
                crossfade = true,
                crossfadeSecs = 6,
                djMix = false,
            ),
        )
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            val t1 = sampleTrack("1", "First").copy(color = RgbColor(200, 50, 80))
            val t2 = sampleTrack("2", "Second").copy(color = RgbColor(30, 140, 220))
            val t3 = sampleTrack("3", "Third").copy(color = RgbColor(80, 200, 100))

            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            guestStore.syncRoomController.joinByInviteUri(hostStore.syncRoomController.state.value.inviteUri!!)
            awaitUntil {
                guestStore.state.value.isSyncRoomGuest &&
                    guestStore.syncRoomController.state.value.let {
                        it.connectedPeers >= 1 &&
                            it.compatibility.status == RoomCompatibilityStatus.FULL_MATCH &&
                            it.activeRoomDjSettings != null
                    }
            }

            // 1) Host pauses mid-transition -> guest clears activeMixVisual
            hostStore.playQueue(listOf(t1, t2, t3), startIndex = 0)
            awaitUntil {
                hostStore.state.value.player.isPlaying &&
                    hostStore.state.value.player.durationSec > 0f &&
                    guestStore.syncRoomController.state.value.isPlaying &&
                    guestStore.state.value.player.currentTrack?.id == "1"
            }

            hostPlayer.emitPosition(175f)
            awaitUntil {
                guestStore.state.value.activeMixVisual != null
            }

            hostStore.togglePlayPause()
            awaitUntil(onTimeout = {
                "pause clear: hostPlay=${hostStore.state.value.player.isPlaying}, guestMix=${guestStore.state.value.activeMixVisual}, guestSync=${guestStore.syncRoomController.state.value}"
            }) {
                !guestStore.syncRoomController.state.value.isPlaying &&
                    guestStore.state.value.activeMixVisual == null
            }
            assertNull(guestStore.state.value.activeMixVisual)

            // 2) Host resumes/plays again, enters transition, then skips mid-transition -> guest clears activeMixVisual
            hostStore.playQueue(listOf(t1, t2, t3), startIndex = 0)
            awaitUntil {
                hostStore.state.value.player.isPlaying &&
                    guestStore.syncRoomController.state.value.isPlaying &&
                    guestStore.state.value.player.currentTrack?.id == "1"
            }

            hostPlayer.emitPosition(175f)
            awaitUntil {
                guestStore.state.value.activeMixVisual != null
            }

            hostStore.nextTrack()
            awaitUntil(onTimeout = {
                "skip clear: hostCur=${hostStore.state.value.player.currentTrack?.id}, guestCur=${guestStore.state.value.player.currentTrack?.id}, guestMix=${guestStore.state.value.activeMixVisual}, guestEvt=${guestStore.syncRoomController.state.value.activeTransitionEvent}"
            }) {
                guestStore.state.value.player.currentTrack?.id == "3" &&
                    guestStore.state.value.activeMixVisual == null
            }
            assertNull(guestStore.state.value.activeMixVisual)
        } finally {
            guestStore.release()
            hostStore.release()
            runtimeJob.cancel()
        }
    }

    @Test
    fun previewQueueExpansionSyncsHostQueueAndIsBlockedForGuest() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var guestExpandRequests = 0
        fun previewMockApi(onArtistTracks: () -> Unit = {}): YaMusicApi {
            val engine = MockEngine.create {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val path = request.url.encodedPath
                    val content = when {
                        path.endsWith("/get-file-info") -> {
                            val trackId = request.url.parameters["trackId"] ?: "101"
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.test/$trackId.mp3"}}}"""
                        }
                        path.endsWith("/artists/42/tracks") -> {
                            onArtistTracks()
                            """
                            {
                              "tracks": [
                                {"id":"101","title":"Song 101","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                                {"id":"102","title":"Song 102","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                                {"id":"103","title":"Song 103","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]},
                                {"id":"104","title":"Song 104","durationMs":180000,"artists":[{"id":"42","name":"Artist 42"}]}
                              ],
                              "pager": {"total": 4}
                            }
                            """.trimIndent()
                        }
                        else -> """{"result":{}}"""
                    }
                    respond(
                        content = content,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
            return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        }

        val hostStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val guestStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true))
        val hostStore = AppStore(
            api = previewMockApi(),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = hostStorage,
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = previewMockApi(onArtistTracks = { guestExpandRequests++ }),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = guestStorage,
            initialNetworkAvailable = true,
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.GUEST && it.connectedPeers >= 1
                }
            }

            // Host plays a preview queue -> expands to 4 tracks and pushes the expanded queue to the guest
            val preview = listOf(sampleTrack("101", "Song 101"), sampleTrack("103", "Song 103"))
            hostStore.playOrTogglePreviewQueueTrack(
                previewTracks = preview,
                startIndex = 0,
                sourceTitle = "Artist 42",
                sourceTarget = "artist-tracks:42",
            )
            awaitUntil(onTimeout = {
                "host=${hostStore.state.value.player.queue.map { it.id }}, guest=${guestStore.state.value.player.queue.map { it.id }}"
            }) {
                runCurrent()
                hostStore.state.value.player.queue.map { it.id } == listOf("101", "102", "103", "104") &&
                    guestStore.state.value.player.queue.map { it.id } == listOf("101", "102", "103", "104")
            }

            // Guest clicking a preview queue must NOT trigger local expansion or overwrite the projected room queue
            val guestPreview = listOf(sampleTrack("901", "Local 1"), sampleTrack("902", "Local 2"))
            guestStore.playOrTogglePreviewQueueTrack(
                previewTracks = guestPreview,
                startIndex = 0,
                sourceTitle = "Artist 42",
                sourceTarget = "artist-tracks:42",
            )
            runCurrent()

            assertEquals(0, guestExpandRequests)
            assertEquals(
                listOf("101", "102", "103", "104"),
                guestStore.state.value.player.queue.map { it.id },
            )
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun openTargetSyncInviteNavigatesAndShowsHintWhenOfflineRoomDisabled() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = false)),
            initialNetworkAvailable = true,
        )
        try {
            guestStore.openTarget("yawave-sync://v1?room=r1&platform=win&mode=LAN_BONJOUR&ip=192.168.1.10&port=8080&token=t1")
            runCurrent()

            assertEquals(AppRoute.SyncRoom, guestStore.state.value.route)
            assertEquals(guestStore.strings.offlineRoomDisabledHint, guestStore.state.value.toast)
            assertFalse(guestStore.syncRoomController.state.value.isActive)
        } finally {
            guestStore.release()
        }
    }

    @Test
    fun openTargetSyncInviteNavigatesAndJoinsHostWhenOfflineRoomEnabled() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val hostStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(dispatcher),
            scope = backgroundScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = FakeAudioPlayer(),
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        try {
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                runCurrent()
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.openTarget(inviteUri)
            awaitUntil {
                runCurrent()
                guestStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.GUEST && it.connectedPeers >= 1
                }
            }

            assertEquals(AppRoute.SyncRoom, guestStore.state.value.route)
            assertTrue(guestStore.syncRoomController.state.value.isActive)
        } finally {
            guestStore.release()
            hostStore.release()
        }
    }

    @Test
    fun guestStopsPlaybackOnLeaveRoomFeatureDisableAndHostClose() = runTest {
        val runtimeJob = SupervisorJob()
        val runtimeScope = CoroutineScope(runtimeJob + Dispatchers.Default)
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 42L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = mockApi(Dispatchers.Default),
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 43L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        try {
            val track = sampleTrack("1", "Room Track")
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                guestStore.state.value.isSyncRoomGuest &&
                    guestStore.syncRoomController.state.value.connectedPeers >= 1
            }

            hostStore.playQueue(listOf(track), startIndex = 0)
            awaitUntil {
                hostPlayer.state.value.status == PlaybackStatus.Playing &&
                    guestPlayer.state.value.status == PlaybackStatus.Playing &&
                    guestStore.state.value.player.isPlaying
            }

            // 1. Guest clicks "Leave room" -> guest audio player stops synchronously, and async teardown does not double-stop new local playback
            val stopsBeforeLeave = guestPlayer.stopCalls
            guestStore.syncRoomController.leaveRoom()
            assertEquals(PlaybackStatus.Idle, guestPlayer.state.value.status)
            assertEquals(stopsBeforeLeave + 1, guestPlayer.stopCalls)
            awaitUntil { !guestStore.state.value.isSyncRoomGuest && !guestStore.state.value.player.isPlaying }
            // Immediately starting local playback must stay Playing even after async teardown completes
            guestStore.playQueue(listOf(sampleTrack("99", "Local Track")), startIndex = 0)
            awaitUntil {
                guestPlayer.state.value.status == PlaybackStatus.Playing &&
                    guestStore.state.value.player.currentTrack?.id == "99"
            }
            withContext(Dispatchers.Default) { delay(100L) }
            assertEquals(PlaybackStatus.Playing, guestPlayer.state.value.status)

            // 2. Rejoin guest, then disable rooms feature -> guest audio player stops synchronously
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                guestStore.state.value.isSyncRoomGuest &&
                    guestPlayer.state.value.status == PlaybackStatus.Playing
            }
            val stopsBeforeDisable = guestPlayer.stopCalls
            guestStore.setOfflineRoomEnabled(false)
            assertEquals(PlaybackStatus.Idle, guestPlayer.state.value.status)
            assertEquals(stopsBeforeDisable + 1, guestPlayer.stopCalls)
            assertFalse(guestStore.syncRoomController.state.value.isActive)
            awaitUntil { !guestStore.state.value.isSyncRoomGuest && !guestStore.state.value.player.isPlaying }

            // 3. Re-enable & rejoin guest, then Host disables rooms -> guest exits & stops while host keeps playing
            guestStore.setOfflineRoomEnabled(true)
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                guestStore.state.value.isSyncRoomGuest &&
                    guestPlayer.state.value.status == PlaybackStatus.Playing
            }
            val hostStopsBeforeClose = hostPlayer.stopCalls
            hostStore.setOfflineRoomEnabled(false)
            awaitUntil(onTimeout = {
                "hostClose: guestActive=${guestStore.syncRoomController.state.value.isActive}, guestStatus=${guestPlayer.state.value.status}"
            }) {
                !guestStore.syncRoomController.state.value.isActive &&
                    !guestStore.state.value.isSyncRoomGuest &&
                    guestPlayer.state.value.status == PlaybackStatus.Idle
            }
            assertEquals(PlaybackStatus.Idle, guestPlayer.state.value.status)
            assertFalse(guestStore.state.value.player.isPlaying)
            assertEquals(PlaybackStatus.Playing, hostPlayer.state.value.status)
            assertEquals(hostStopsBeforeClose, hostPlayer.stopCalls)
        } finally {
            guestStore.release()
            hostStore.release()
            runtimeJob.cancel()
        }
    }

    @Test
    fun hostAndGuestUpdateLyricsWhenHostSwitchesTracksAndPreserveGuestLyricsOnQueueTailChange() = runTest {
        val runtimeJob = SupervisorJob()
        val runtimeScope = CoroutineScope(runtimeJob + Dispatchers.Default)
        val lyricsEngine = MockEngine.create {
            this.dispatcher = Dispatchers.Default
            addHandler { request ->
                val path = request.url.encodedPath
                val content = when {
                    path.endsWith("/get-file-info") -> {
                        val trackId = request.url.parameters["trackId"] ?: "1"
                        """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.test/$trackId.mp3"}}}"""
                    }
                    path == "/tracks/1/lyrics" ->
                        """{"result":{"downloadUrl":"https://cdn.test/lyrics/1.lrc","major":{"prettyName":"Yandex"}}}"""
                    path == "/lyrics/1.lrc" -> "[00:01.00] Host track one lyric"
                    path == "/tracks/2/lyrics" ->
                        """{"result":{"downloadUrl":"https://cdn.test/lyrics/2.lrc","major":{"prettyName":"Yandex"}}}"""
                    path == "/lyrics/2.lrc" -> "[00:01.00] Host track two lyric"
                    else -> """{"result":{}}"""
                }
                respond(
                    content = content,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val hostApi = YaMusicApi(HttpClient(lyricsEngine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val guestApi = YaMusicApi(HttpClient(lyricsEngine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val hostPlayer = FakeAudioPlayer()
        val guestPlayer = FakeAudioPlayer()
        val hostStore = AppStore(
            api = hostApi,
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 51L, login = "host"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = hostPlayer,
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        val guestStore = AppStore(
            api = guestApi,
            scope = runtimeScope,
            initialAccount = AccountStatusResult(
                account = AccountInfo(uid = 52L, login = "guest"),
                plus = PlusInfo(hasPlus = true),
            ),
            audioPlayer = guestPlayer,
            settingsStorage = FakeSettingsStorage(PersistedSettings(offlineRoomEnabled = true)),
            initialNetworkAvailable = true,
        )
        try {
            val track1 = sampleTrack("1", "Song One")
            val track2 = sampleTrack("2", "Song Two")
            val track3 = sampleTrack("3", "Song Three")
            hostStore.syncRoomController.startHostRoom(preferBleOnly = false)
            awaitUntil {
                hostStore.syncRoomController.state.value.let {
                    it.isActive && it.role == SyncRole.HOST && !it.inviteUri.isNullOrBlank()
                }
            }
            val inviteUri = hostStore.syncRoomController.state.value.inviteUri!!
            guestStore.syncRoomController.joinByInviteUri(inviteUri)
            awaitUntil {
                guestStore.state.value.isSyncRoomGuest &&
                    guestStore.syncRoomController.state.value.connectedPeers >= 1
            }

            hostStore.playQueue(listOf(track1, track2), startIndex = 0)
            awaitUntil(onTimeout = {
                "track1 lyrics: host=${hostStore.state.value.player.lyrics}, guest=${guestStore.state.value.player.lyrics}"
            }) {
                hostStore.state.value.player.lyrics?.synced?.firstOrNull()?.text == "Host track one lyric" &&
                    guestStore.state.value.player.lyrics?.synced?.firstOrNull()?.text == "Host track one lyric"
            }

            // Updating upcoming tracks on host must not wipe guest lyrics for the active track
            hostStore.appendToQueue(track3)
            awaitUntil {
                guestStore.state.value.player.queue.any { it.id == "3" }
            }
            assertEquals(
                "Host track one lyric",
                guestStore.state.value.player.lyrics?.synced?.firstOrNull()?.text,
            )

            // Switching track on host must update lyrics on both host and guest
            hostStore.nextTrack()
            awaitUntil(onTimeout = {
                "track2 lyrics: host=${hostStore.state.value.player.lyrics}, guest=${guestStore.state.value.player.lyrics}"
            }) {
                hostStore.state.value.player.currentTrack?.id == "2" &&
                    guestStore.state.value.player.currentTrack?.id == "2" &&
                    hostStore.state.value.player.lyrics?.synced?.firstOrNull()?.text == "Host track two lyric" &&
                    guestStore.state.value.player.lyrics?.synced?.firstOrNull()?.text == "Host track two lyric"
            }
        } finally {
            guestStore.release()
            hostStore.release()
            runtimeJob.cancel()
        }
    }
}