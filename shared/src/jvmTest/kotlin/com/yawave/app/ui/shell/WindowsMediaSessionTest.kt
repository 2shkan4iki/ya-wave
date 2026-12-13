package com.yawave.app.ui.shell

import com.yawave.app.network.YaMusicApi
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
