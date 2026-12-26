package com.yawave.app.ui.shell

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WindowsMediaSessionTest {

    @Test
    fun winRtGuidBytesUsesMixedEndianEncoding() {
        // ISystemMediaTransportControlsInterop: DDB0472D-C911-4A1F-86D9-DC3D71A95F5A
        val interop = winRtGuidBytes("DDB0472D-C911-4A1F-86D9-DC3D71A95F5A")
        assertContentEquals(
            byteArrayOf(
                0x2D, 0x47, 0xB0.toByte(), 0xDD.toByte(), // Data1 LE
                0x11, 0xC9.toByte(),                     // Data2 LE
                0x1F, 0x4A,                              // Data3 LE
                0x86.toByte(), 0xD9.toByte(),            // Data4[0..1] BE
                0xDC.toByte(), 0x3D, 0x71, 0xA9.toByte(), 0x5F, 0x5A, // Data4[2..7] BE
            ),
            interop,
        )

        // ISystemMediaTransportControls: 99FA3FF4-1742-42A6-902E-087D41F965EC
        val smtc = winRtGuidBytes("99FA3FF4-1742-42A6-902E-087D41F965EC")
        assertContentEquals(
            byteArrayOf(
                0xF4.toByte(), 0x3F, 0xFA.toByte(), 0x99.toByte(),
                0x42, 0x17,
                0xA6.toByte(), 0x42,
                0x90.toByte(), 0x2E, 0x08, 0x7D, 0x41, 0xF9.toByte(), 0x65, 0xEC.toByte(),
            ),
            smtc,
        )

        // ITypedEventHandler<SMTC, ButtonPressedEventArgs>: 0557E996-7B23-5BAE-AA81-EA0D671143A4
        val btnHandler = winRtGuidBytes("0557E996-7B23-5BAE-AA81-EA0D671143A4")
        assertContentEquals(
            byteArrayOf(
                0x96.toByte(), 0xE9.toByte(), 0x57, 0x05,
                0x23, 0x7B,
                0xAE.toByte(), 0x5B,
                0xAA.toByte(), 0x81.toByte(), 0xEA.toByte(), 0x0D, 0x67, 0x11, 0x43, 0xA4.toByte(),
            ),
            btnHandler,
        )

        // ISystemMediaTransportControls2: EA98D2F6-7F3C-4AF2-A586-72889808EFB1
        val smtc2 = winRtGuidBytes("EA98D2F6-7F3C-4AF2-A586-72889808EFB1")
        assertContentEquals(
            byteArrayOf(
                0xF6.toByte(), 0xD2.toByte(), 0x98.toByte(), 0xEA.toByte(),
                0x3C, 0x7F,
                0xF2.toByte(), 0x4A,
                0xA5.toByte(), 0x86.toByte(), 0x72, 0x88.toByte(), 0x98.toByte(), 0x08, 0xEF.toByte(), 0xB1.toByte(),
            ),
            smtc2,
        )

        // ITypedEventHandler<SMTC, ShuffleEnabledChangeRequestedEventArgs>: 17ECEA80-27E4-5DAE-ABB4-C858AD1C5307
        val shuffleHandler = winRtGuidBytes("17ECEA80-27E4-5DAE-ABB4-C858AD1C5307")
        assertContentEquals(
            byteArrayOf(
                0x80.toByte(), 0xEA.toByte(), 0xEC.toByte(), 0x17,
                0xE4.toByte(), 0x27,
                0xAE.toByte(), 0x5D,
                0xAB.toByte(), 0xB4.toByte(), 0xC8.toByte(), 0x58, 0xAD.toByte(), 0x1C, 0x53, 0x07,
            ),
            shuffleHandler,
        )

        // ITypedEventHandler<SMTC, AutoRepeatModeChangeRequestedEventArgs>: A6214BDE-02D5-55B3-AB0D-C6031BE70DA1
        val autoRepeatHandler = winRtGuidBytes("A6214BDE-02D5-55B3-AB0D-C6031BE70DA1")
        assertContentEquals(
            byteArrayOf(
                0xDE.toByte(), 0x4B, 0x21, 0xA6.toByte(),
                0xD5.toByte(), 0x02,
                0xB3.toByte(), 0x55,
                0xAB.toByte(), 0x0D, 0xC6.toByte(), 0x03, 0x1B, 0xE7.toByte(), 0x0D, 0xA1.toByte(),
            ),
            autoRepeatHandler,
        )
    }

    @Test
    fun timeSpanConversionAndTimelineClampingWorkCorrectly() {
        assertEquals(0L, msToWinRtTicks(-500L))
        assertEquals(0L, msToWinRtTicks(0L))
        assertEquals(123_450_000L, msToWinRtTicks(12_345L))
        assertEquals(Long.MAX_VALUE / 10_000L * 10_000L, msToWinRtTicks(Long.MAX_VALUE))

        assertEquals(0f, winRtTicksToSeconds(-10_000_000L))
        assertEquals(0f, winRtTicksToSeconds(0L))
        assertEquals(12.5f, winRtTicksToSeconds(125_000_000L), 0.0001f)

        // Normal track position within duration
        val normal = computeSmtcTimelineTicks(durationMs = 180_000L, positionMs = 45_000L)
        assertEquals(0L, normal.startTicks)
        assertEquals(0L, normal.minSeekTicks)
        assertEquals(1_800_000_000L, normal.endTicks)
        assertEquals(1_800_000_000L, normal.maxSeekTicks)
        assertEquals(450_000_000L, normal.positionTicks)

        // Negative position clamps to 0
        val negativePos = computeSmtcTimelineTicks(durationMs = 100_000L, positionMs = -2_000L)
        assertEquals(1_000_000_000L, negativePos.endTicks)
        assertEquals(0L, negativePos.positionTicks)

        // Position exceeding duration raises end/maxSeek to match position without underflow/mismatch
        val overDuration = computeSmtcTimelineTicks(durationMs = 60_000L, positionMs = 62_500L)
        assertEquals(625_000_000L, overDuration.endTicks)
        assertEquals(625_000_000L, overDuration.maxSeekTicks)
        assertEquals(625_000_000L, overDuration.positionTicks)

        // Zero duration yields all-zero timeline
        val zeroDuration = computeSmtcTimelineTicks(durationMs = 0L, positionMs = 5_000L)
        assertEquals(SmtcTimelineTicks(0L, 0L, 0L, 0L, 0L), zeroDuration)
    }

    @Test
    fun smtcButtonMappingCoversSupportedTransportButtons() {
        assertEquals(SystemMediaAction.Play, mapSmtcButtonToAction(0))
        assertEquals(SystemMediaAction.Pause, mapSmtcButtonToAction(1))
        assertEquals(SystemMediaAction.Stop, mapSmtcButtonToAction(2))
        assertEquals(SystemMediaAction.NextTrack, mapSmtcButtonToAction(6))
        assertEquals(SystemMediaAction.PrevTrack, mapSmtcButtonToAction(7))

        assertNull(mapSmtcButtonToAction(3)) // Record
        assertNull(mapSmtcButtonToAction(4)) // FastForward
        assertNull(mapSmtcButtonToAction(5)) // Rewind
        assertNull(mapSmtcButtonToAction(-1))
    }

    @Test
    fun smtcAutoRepeatModeMappingRoundtripsValidValues() {
        assertEquals(0, mapRepeatModeToSmtcAutoRepeatMode(RepeatMode.Off))
        assertEquals(1, mapRepeatModeToSmtcAutoRepeatMode(RepeatMode.One))
        assertEquals(2, mapRepeatModeToSmtcAutoRepeatMode(RepeatMode.All))

        assertEquals(RepeatMode.Off, mapSmtcAutoRepeatModeToRepeatMode(0))
        assertEquals(RepeatMode.One, mapSmtcAutoRepeatModeToRepeatMode(1))
        assertEquals(RepeatMode.All, mapSmtcAutoRepeatModeToRepeatMode(2))
        assertNull(mapSmtcAutoRepeatModeToRepeatMode(-1))
        assertNull(mapSmtcAutoRepeatModeToRepeatMode(3))
    }

    @Test
    fun platformMediaMetadataAndSyncTrackerReflectShuffleAndRepeatMode() {
        val track = Track(id = "t1", title = "Track 1", artists = "Artist", durationMs = 120_000L)
        val metaDefault = buildPlatformMediaMetadata(PlayerUiState(queue = listOf(track), index = 0))
        assertEquals(false, metaDefault?.isShuffled)
        assertEquals(RepeatMode.Off, metaDefault?.repeatMode)

        val metaShuffledRepeatOne = buildPlatformMediaMetadata(
            PlayerUiState(
                queue = listOf(track),
                index = 0,
                shuffle = true,
                repeatMode = RepeatMode.One,
            ),
        )
        assertEquals(true, metaShuffledRepeatOne?.isShuffled)
        assertEquals(RepeatMode.One, metaShuffledRepeatOne?.repeatMode)

        val metaRepeatAll = buildPlatformMediaMetadata(
            PlayerUiState(
                queue = listOf(track),
                index = 0,
                shuffle = false,
                repeatMode = RepeatMode.All,
            ),
        )
        assertEquals(false, metaRepeatAll?.isShuffled)
        assertEquals(RepeatMode.All, metaRepeatAll?.repeatMode)

        var nowMs = 5_000L
        val coordinator = SmtcTimelineSyncCoordinator(clockMs = { nowMs })
        val tracker = NowPlayingSyncTracker(clockMs = { nowMs })

        val base = metaDefault!!
        assertTrue(tracker.shouldPublish(base))
        coordinator.recordMetadataPublished(base)

        // Changing shuffle or repeatMode triggers NowPlayingSyncTracker publish and defers timeline-only in coordinator
        val shuffled = base.copy(isShuffled = true)
        assertTrue(tracker.shouldPublish(shuffled))
        assertFalse(coordinator.shouldPushTimelineOnly(shuffled))

        coordinator.recordMetadataPublished(shuffled)
        val repeatAll = shuffled.copy(repeatMode = RepeatMode.All)
        assertTrue(tracker.shouldPublish(repeatAll))
        assertFalse(coordinator.shouldPushTimelineOnly(repeatAll))
    }

    @Test
    fun timelineSyncCoordinatorHandlesDriftPeriodicRefreshAndMetadataChanges() {
        var nowMs = 10_000L
        val coordinator = SmtcTimelineSyncCoordinator(
            driftThresholdMs = 900L,
            periodicRefreshMs = 4_500L,
            clockMs = { nowMs },
        )

        val base = PlatformMediaMetadata(
            trackId = "t1",
            title = "Track 1",
            artists = listOf("Artist"),
            album = "Album",
            coverUrl = "https://example.com/cover.jpg",
            durationMs = 200_000L,
            positionMs = 1_000L,
            isPlaying = true,
            canGoNext = true,
            canGoPrevious = true,
        )

        // Before initial metadata is recorded, SideEffect defers to LaunchedEffect updateMetadata
        assertFalse(coordinator.shouldPushTimelineOnly(base))

        coordinator.recordMetadataPublished(base)

        // Normal 250ms tick stays under drift threshold -> suppressed
        nowMs += 250L
        assertFalse(coordinator.shouldPushTimelineOnly(base.copy(positionMs = 1_250L)))

        // Seek jump > 900ms -> immediate timeline push
        nowMs += 250L
        assertTrue(coordinator.shouldPushTimelineOnly(base.copy(positionMs = 35_000L)))

        // Periodic refresh after >= 4500ms of smooth playing
        nowMs += 4_500L
        assertTrue(coordinator.shouldPushTimelineOnly(base.copy(positionMs = 39_500L)))

        // Immediately after periodic push, normal tick is suppressed again
        nowMs += 250L
        assertFalse(coordinator.shouldPushTimelineOnly(base.copy(positionMs = 39_750L)))

        // Force sync triggers even for zero position delta
        coordinator.requestForceSync()
        assertTrue(coordinator.shouldPushTimelineOnly(base.copy(positionMs = 39_750L)))

        // Play/pause or track changes defer to updateMetadata() rather than double-pushing in SideEffect
        assertFalse(coordinator.shouldPushTimelineOnly(base.copy(isPlaying = false)))
        coordinator.recordMetadataPublished(base.copy(isPlaying = false, positionMs = 39_750L))

        // While paused, elapsed time does NOT trigger periodic refresh
        nowMs += 10_000L
        assertFalse(coordinator.shouldPushTimelineOnly(base.copy(isPlaying = false, positionMs = 39_750L)))

        // Seek while paused (> 900ms) DOES push immediately
        assertTrue(coordinator.shouldPushTimelineOnly(base.copy(isPlaying = false, positionMs = 50_000L)))

        // DJ tempo matching & buffering transitions on the same track push timeline/rate immediately
        val djCueIn = base.copy(positionMs = 18_000L, isPlaying = true, playbackRate = 1.08f, isBuffering = true, syncEpoch = 1L)
        coordinator.recordMetadataPublished(djCueIn)

        // Buffering -> playing immediately pushes timeline & rate
        val djLive = djCueIn.copy(isBuffering = false, syncEpoch = 2L)
        assertTrue(coordinator.shouldPushTimelineOnly(djLive))

        // Tempo-matched tick (1000ms * 1.08 = 1080ms) stays within drift threshold -> suppressed
        nowMs += 1_000L
        assertFalse(coordinator.shouldPushTimelineOnly(djLive.copy(positionMs = 19_080L)))

        // Tempo settles back to 1.0x -> immediate push
        nowMs += 200L
        assertTrue(coordinator.shouldPushTimelineOnly(djLive.copy(positionMs = 19_280L, playbackRate = 1.0f, syncEpoch = 3L)))
    }

    @Test
    fun windowsMediaControllerIsSafeNoOpOnNonWindowsOs() {
        assertTrue(isWindowsMediaOs("Windows 11"))
        assertTrue(isWindowsMediaOs("Windows 10"))
        assertFalse(isWindowsMediaOs("Linux"))
        assertFalse(isWindowsMediaOs("Mac OS X"))
        assertFalse(isWindowsMediaOs("Darwin"))

        val controller = WindowsMediaController(
            callbacks = WindowsMediaCallbacks(onAction = {}, onSeekToSec = {}),
            isWindows = { false },
        )
        assertFalse(controller.start())

        val sample = PlatformMediaMetadata(
            trackId = "t1",
            title = "Title",
            artists = listOf("Artist"),
            album = "Album",
            coverUrl = null,
            durationMs = 120_000L,
            positionMs = 10_000L,
            isPlaying = true,
            canGoNext = true,
            canGoPrevious = false,
        )
        controller.updateMetadata(sample, byteArrayOf(1, 2, 3))
        controller.updateTimeline(sample)
        controller.updateMetadata(null, null)
        controller.close()
        // Repeated close is also safe
        controller.close()
    }

    @Test
    fun loadCoverArtBytesSupportsLocalFilesFileUrisAndHttpWithSizeCap() = runTest {
        val tempFile = Files.createTempFile("yawave-cover-", ".jpg")
        try {
            val payload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
            Files.write(tempFile, payload)

            assertContentEquals(payload, loadCoverArtBytes(tempFile.toAbsolutePath().toString(), null))
            assertContentEquals(payload, loadCoverArtBytes(tempFile.toUri().toString(), null))
            assertNull(loadCoverArtBytes(tempFile.toAbsolutePath().toString(), null, maxBytes = 4))
            assertNull(loadCoverArtBytes(null, null))
            assertNull(loadCoverArtBytes("   ", null))
        } finally {
            Files.deleteIfExists(tempFile)
        }

        val okBytes = byteArrayOf(10, 20, 30, 40)
        val tooLargeBytes = ByteArray(100) { 7 }
        val api = YaMusicApi(
            HttpClient(MockEngine { request ->
                when (request.url.encodedPath) {
                    "/ok.jpg" -> respond(
                        content = okBytes,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "image/jpeg"),
                    )
                    "/big.jpg" -> respond(
                        content = tooLargeBytes,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "image/jpeg"),
                    )
                    else -> respond(
                        content = ByteArray(0),
                        status = HttpStatusCode.NotFound,
                    )
                }
            }),
        )
        try {
            assertContentEquals(okBytes, loadCoverArtBytes("https://example.com/ok.jpg", api, maxBytes = 64))
            assertNull(loadCoverArtBytes("https://example.com/big.jpg", api, maxBytes = 64))
            assertNull(loadCoverArtBytes("https://example.com/missing.jpg", api, maxBytes = 64))
        } finally {
            api.close()
        }
    }
}
