package com.yawave.app.ui.shell

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.SyncLine
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.theme.RgbColor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class FullscreenLyricsAndTintTest {

    @Test
    fun emptyLinesReturnsInactiveState() {
        val st = computeLyricsSyncState(emptyList(), 12.5f)
        assertEquals(LyricsPhase.Active, st.phase)
        assertEquals(-1, st.activeIndex)
        assertEquals(-1, st.targetIndex)
        assertEquals(0, st.countdownSec)
    }

    @Test
    fun waitingAndCountdownPhasesBeforeFirstLine() {
        val lines = listOf(
            SyncLine(from = 10f, to = 15f, text = "First"),
            SyncLine(from = 15f, to = 20f, text = "Second"),
        )
        // More than 3 seconds before first line -> Waiting
        val waiting = computeLyricsSyncState(lines, 4f)
        assertEquals(LyricsPhase.Waiting, waiting.phase)
        assertEquals(-1, waiting.activeIndex)

        // Within 3 seconds -> Countdown 3, 2, 1
        val cd3 = computeLyricsSyncState(lines, 7.2f)
        assertEquals(LyricsPhase.Countdown, cd3.phase)
        assertEquals(3, cd3.countdownSec)

        val cd2 = computeLyricsSyncState(lines, 8.5f)
        assertEquals(LyricsPhase.Countdown, cd2.phase)
        assertEquals(2, cd2.countdownSec)

        val cd1 = computeLyricsSyncState(lines, 9.8f)
        assertEquals(LyricsPhase.Countdown, cd1.phase)
        assertEquals(1, cd1.countdownSec)
    }

    @Test
    fun exactBoundaryAdvancesToNextLine() {
        val lines = listOf(
            SyncLine(from = 10f, to = 15f, text = "First"),
            SyncLine(from = 15f, to = 20f, text = "Second"),
            SyncLine(from = 20f, to = null, text = "Third"),
        )
        val atStart = computeLyricsSyncState(lines, 10f)
        assertEquals(LyricsPhase.Active, atStart.phase)
        assertEquals(0, atStart.activeIndex)
        assertEquals(0, atStart.targetIndex)

        // Exact boundary 15f must advance to line 1, not stick on line 0
        val atBoundary = computeLyricsSyncState(lines, 15f)
        assertEquals(LyricsPhase.Active, atBoundary.phase)
        assertEquals(1, atBoundary.activeIndex)
        assertEquals(1, atBoundary.targetIndex)

        // Last line with null `to` stays active indefinitely
        val atEnd = computeLyricsSyncState(lines, 99f)
        assertEquals(LyricsPhase.Active, atEnd.phase)
        assertEquals(2, atEnd.activeIndex)
        assertEquals(2, atEnd.targetIndex)
    }

    @Test
    fun gapBetweenLinesKeepsTargetAnchored() {
        val lines = listOf(
            SyncLine(from = 5f, to = 10f, text = "Verse 1"),
            SyncLine(from = 18f, to = 25f, text = "Verse 2"),
        )
        val inGap = computeLyricsSyncState(lines, 14f)
        assertEquals(LyricsPhase.Active, inGap.phase)
        assertEquals(-1, inGap.activeIndex)
        assertEquals(0, inGap.targetIndex)

        val finished = computeLyricsSyncState(lines, 26f)
        assertEquals(LyricsPhase.Finished, finished.phase)
        assertEquals(-1, finished.activeIndex)
        assertEquals(1, finished.targetIndex)
    }

    @Test
    fun linesWithoutEndTimestampsTrackLatestStartedLine() {
        val lines = listOf(
            SyncLine(from = 0f, to = null, text = "Line 0"),
            SyncLine(from = 4f, to = null, text = "Line 1"),
            SyncLine(from = 8f, to = null, text = "Line 2"),
        )
        assertEquals(0, computeLyricsSyncState(lines, 0f).activeIndex)
        assertEquals(1, computeLyricsSyncState(lines, 5.5f).activeIndex)
        assertEquals(2, computeLyricsSyncState(lines, 12f).activeIndex)
    }

    @Test
    fun fullscreenTintColorHandlesNullAndBrightCovers() {
        val fallback = Color(0xFF23262A)
        assertEquals(fallback, fullscreenTintColor(null, fallback))

        val cyanTint = fullscreenTintColor(RgbColor(0x9E, 0xF2, 0xF2), fallback)
        assertTrue(cyanTint.alpha == 1f)
        // Cyan cover should keep blue/green > red and stay moderately dark for white text contrast
        assertTrue(cyanTint.green > cyanTint.red)
        assertTrue(cyanTint.blue > cyanTint.red)
        assertTrue(cyanTint.red in 0.15f..0.45f)
        assertTrue(cyanTint.green in 0.25f..0.55f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fullscreenAndSidePanelTogglingResetsOnClose() = runTest {
        val client = HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        val store = AppStore(api = YaMusicApi(client = client), scope = backgroundScope)

        try {
            // Opening Queue while fullscreen is closed opens fullscreen with Queue panel
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Queue, store.state.value.player.sidePanel)

            // Closing fullscreen resets sidePanel to None
            store.setFullscreen(false)
            assertFalse(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)

            // Opening Queue again while closed must re-open fullscreen with Queue (not toggle to None)
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Queue, store.state.value.player.sidePanel)

            // Toggling Queue while already open closes only the side panel, keeps fullscreen open
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)

            // Switching to Lyrics opens Lyrics panel
            store.toggleSidePanel(PlayerSidePanel.Lyrics)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Lyrics, store.state.value.player.sidePanel)

            // Navigating to another route (e.g. from TrackDropdownMenu inside FullscreenPlayer) closes fullscreen
            store.navigate(AppRoute.Artist("42"))
            assertFalse(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)
            assertEquals(AppRoute.Artist("42"), store.state.value.route)
            runCurrent()
        } finally {
            store.release()
            client.close()
        }
    }

    @Test
    fun parsedLrcWithInstrumentalBreakAdvancesCleanly() {
        val lrc = JsonParsers.parseLrc("[00:04.64] Uh, check\n[00:05.99] \n[01:15.26] Are you listening?\n[01:20.00]")
        assertEquals(3, lrc.size)
        assertEquals("", lrc[1].text)

        val first = computeLyricsSyncState(lrc, 5.0f)
        assertEquals(0, first.activeIndex)

        val duringBreak = computeLyricsSyncState(lrc, 30.0f)
        assertEquals(LyricsPhase.Active, duringBreak.phase)
        assertEquals(1, duringBreak.activeIndex)

        val afterBreak = computeLyricsSyncState(lrc, 76.0f)
        assertEquals(2, afterBreak.activeIndex)

        val finished = computeLyricsSyncState(lrc, 81.0f)
        assertEquals(LyricsPhase.Finished, finished.phase)
    }
}
