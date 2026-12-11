package com.yawave.app.ui.state

import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqProcessor
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.network.runSuspendCatching
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IosAuditFixesTest {

    private fun mockSlowSearchApi(delayMs: Long = 500L): YaMusicApi {
        val engine = MockEngine { req ->
            if (req.url.encodedPath.contains("/search")) {
                delay(delayMs)
            }
            respond(
                content = """{"result":{"tracks":{"results":[]},"artists":{"results":[]},"albums":{"results":[]},"playlists":{"results":[]}}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        return YaMusicApi(HttpClient(engine))
    }

    @Test
    fun runSuspendCatchingRethrowsCancellationException() = runTest {
        assertFailsWith<CancellationException> {
            runSuspendCatching {
                throw CancellationException("job cancelled")
            }
        }
    }

    @Test
    fun rapidSearchQueryUpdatesDoNotLeakCancellationError() = runTest {
        val api = mockSlowSearchApi(delayMs = 400L)
        val store = AppStore(api = api, scope = backgroundScope)

        store.updateSearchQuery("a")
        advanceTimeBy(300L)
        runCurrent()
        // Cancel first in-flight search with a new query
        store.updateSearchQuery("ab")
        advanceTimeBy(800L)
        runCurrent()

        assertNull(store.state.value.search.error, "Search cancellation must never set search.error")

        api.close()
    }

    @Test
    fun prevAndNextCandidatesAndSkipToPrevTrackWorkRegardlessOfPosition() = runTest {
        val api = mockSlowSearchApi(0L)
        val store = AppStore(api = api, scope = backgroundScope)
        val tracks = listOf(
            Track(id = "t1", title = "One", artists = "A", durationMs = 120_000L),
            Track(id = "t2", title = "Two", artists = "B", durationMs = 120_000L),
            Track(id = "t3", title = "Three", artists = "C", durationMs = 120_000L),
        )
        store.playQueue(tracks, startIndex = 1)
        assertEquals("t1", store.prevTrackCandidate()?.id)
        assertEquals("t3", store.nextTrackCandidate()?.id)

        // Advance past 3s so prevTrack() would restart, while skipToPrevTrack() switches to t1
        store.seekToPosition(20f)
        store.skipToPrevTrack()
        assertEquals("t1", store.state.value.player.currentTrack?.id)
        assertNull(store.prevTrackCandidate())
        assertEquals("t2", store.nextTrackCandidate()?.id)

        api.close()
    }

    @Test
    fun syncToTabRootKeepsRouteInsideCurrentTab() = runTest {
        val api = mockSlowSearchApi(0L)
        val store = AppStore(api = api, scope = backgroundScope)
        store.navigate(AppRoute.Wave)
        store.navigate(AppRoute.Collection)
        store.navigate(AppRoute.Artist("123"))

        store.syncToTabRoot(AppRoute.Collection)
        assertEquals(AppRoute.Collection, store.state.value.route)

        api.close()
    }

    @Test
    fun syncRouteUpdatesStateAndRouterAfterIntermediatePop() = runTest {
        val api = mockSlowSearchApi(0L)
        val store = AppStore(api = api, scope = backgroundScope)
        store.navigate(AppRoute.Wave)
        store.navigate(AppRoute.Collection)
        store.navigate(AppRoute.Artist("123"))
        store.navigate(AppRoute.ListPage("album:456", "Album"))
        // Switch tab and return so global history has another tab between entries
        store.navigate(AppRoute.Search)
        store.navigate(AppRoute.ListPage("album:456", "Album"))

        // SwiftUI pops intermediate route back to Artist("123") inside Collection tab
        store.syncRoute(AppRoute.Artist("123"))
        assertEquals(AppRoute.Artist("123"), store.state.value.route)
        assertEquals(NavDirection.Back, store.state.value.navDirection)

        // Calling syncRoute again with the already-active route is a safe no-op
        store.syncRoute(AppRoute.Artist("123"))
        assertEquals(AppRoute.Artist("123"), store.state.value.route)

        api.close()
    }

    @Test
    fun effectiveCrossfadeDurationPrefersActualPlayerDurationWhenPositive() {
        // Actual stream shorter than metadata duration
        assertEquals(150f, effectiveCrossfadeDurationSec(reportedDurationSec = 150f, metadataDurationSec = 180f))
        // Actual stream longer than metadata duration
        assertEquals(205f, effectiveCrossfadeDurationSec(reportedDurationSec = 205f, metadataDurationSec = 180f))
        // Fallback to metadata when player hasn't reported duration yet or value is invalid
        assertEquals(180f, effectiveCrossfadeDurationSec(reportedDurationSec = 0f, metadataDurationSec = 180f))
        assertEquals(180f, effectiveCrossfadeDurationSec(reportedDurationSec = -5f, metadataDurationSec = 180f))
        assertEquals(180f, effectiveCrossfadeDurationSec(reportedDurationSec = Float.NaN, metadataDurationSec = 180f))
        assertEquals(180f, effectiveCrossfadeDurationSec(reportedDurationSec = Float.POSITIVE_INFINITY, metadataDurationSec = 180f))
        // Negative metadata clamps to 0f
        assertEquals(0f, effectiveCrossfadeDurationSec(reportedDurationSec = 0f, metadataDurationSec = -10f))
    }

    @Test
    fun audioEqProcessorModifiesSamplesWhenEnabled() {
        val processor = AudioEqProcessor(sampleRate = 48_000f, channels = 2)
        val boostPreset = AudioEqSettings(
            enabled = true,
            presetIndex = 5,
            preamp = 1.25f,
            gains = AudioEq.PRESETS[5].gains,
        )
        processor.update(boostPreset)

        var maxDelta = 0f
        for (i in 0 until 128) {
            val input = 0.25f
            val out = processor.processSample(input, 0)
            maxDelta = maxOf(maxDelta, kotlin.math.abs(out - input))
        }
        assertTrue(maxDelta > 0.01f, "Enabled EQ must alter PCM samples")
        assertNotEquals(0.25f, processor.processSample(0.25f, 0))
    }
}
