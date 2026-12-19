package com.yawave.app.ui.state

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.ui.HostApprovedGuestAction
import com.yawave.app.ui.i18n.EnStrings
import com.yawave.app.ui.i18n.RuStrings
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineRoomStoreIntegrationTest {

    private class FakeSettingsStorage(initial: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        var stored: PersistedSettings = initial
        override fun load(): PersistedSettings = stored
        override fun save(settings: PersistedSettings) {
            stored = settings
        }
    }

    private fun mockApi(dispatcher: kotlinx.coroutines.CoroutineDispatcher): YaMusicApi {
        val engine = MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        return YaMusicApi(HttpClient(engine))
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
            assertEquals(store.strings.offlineRoomTrackNotDownloadedToast, store.state.value.toast)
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
}