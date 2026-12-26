package com.yawave.app.network.reporting

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.LrclibApi
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
class PlayTrackerAndReporterTest {

    private val json = HttpClientFactory.json

    private fun mockApi(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): YaMusicApi {
        val engine = MockEngine(handler)
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(json) }
        }
        return YaMusicApi(
            client = client,
            initialToken = "test_token",
            deviceIdProvider = { "0123456789abcdef0123456789abcdef" },
            isAndroid = false,
            lrclib = LrclibApi(client),
        )
    }

    private fun MockRequestHandleScope.respondOkJson(body: String = """{"result":"ok"}"""): HttpResponseData =
        respond(
            content = body,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )

    private fun sampleTrack(
        id: String = "1001",
        albumId: String? = "2002",
        durationMs: Long = 180_000L,
        batchId: String = "batch-1",
        rememberPosition: Boolean = false,
    ): Track = Track(
        id = id,
        albumId = albumId,
        title = "Track $id",
        durationMs = durationMs,
        batchId = batchId,
        rememberPosition = rememberPosition,
    )

    private class FakeTransport(
        var onReportPlays: suspend (List<PlayEventPayload>, String) -> Result<Unit> = { _, _ -> Result.success(Unit) },
        var onSaveProgress: suspend (String, Long, Long, Boolean, String) -> Result<Unit> = { _, _, _, _, _ -> Result.success(Unit) },
    ) : PlayReportingTransport {
        val playCalls = mutableListOf<Pair<List<PlayEventPayload>, String>>()
        val progressCalls = mutableListOf<ReportDelivery.ProgressDelivery>()

        override suspend fun reportPlays(plays: List<PlayEventPayload>, clientNowIso: String): Result<Unit> {
            playCalls.add(plays to clientNowIso)
            return onReportPlays(plays, clientNowIso)
        }

        override suspend fun saveStreamProgress(
            trackId: String,
            positionSec: Long,
            trackLengthSec: Long,
            finished: Boolean,
            timestampIso: String,
        ): Result<Unit> {
            progressCalls.add(
                ReportDelivery.ProgressDelivery(trackId, positionSec, trackLengthSec, finished, timestampIso, 0L),
            )
            return onSaveProgress(trackId, positionSec, trackLengthSec, finished, timestampIso)
        }
    }

    // ---------- PlayEventPayload.toWireJson ----------

    @Test
    fun toWireJsonFormatsCamelCaseRoundsSecondsAndOmitsNulls() {
        val payload = PlayEventPayload(
            playId = "play-1",
            trackId = "t1",
            albumId = "a1",
            playlistId = "123:456",
            timestampIso = "2026-10-29T21:00:01.000Z",
            startTimestampIso = "2026-10-29T21:00:00.000Z",
            totalPlayedSeconds = 12.3456,
            startPositionSeconds = 1.2344,
            endPositionSeconds = 13.5801,
            trackLengthSeconds = 180.9999,
            changeReason = null,
            context = "playlist",
            contextItem = "123:456",
            radioSessionId = null,
            batchId = "b1",
            navigationId = null,
            playbackActionId = null,
            fromCache = true,
            seek = true,
            pause = false,
            isRepeated = true,
            isLivePlayableIndex = false,
        )

        val wire = payload.toWireJson()
        assertEquals("yawave", wire["from"]?.jsonPrimitive?.content)
        assertEquals("play-1", wire["playId"]?.jsonPrimitive?.content)
        assertEquals("t1", wire["trackId"]?.jsonPrimitive?.content)
        assertEquals("a1", wire["albumId"]?.jsonPrimitive?.content)
        assertEquals("123:456", wire["playlistId"]?.jsonPrimitive?.content)
        assertEquals("2026-10-29T21:00:01.000Z", wire["timestamp"]?.jsonPrimitive?.content)
        assertEquals("2026-10-29T21:00:00.000Z", wire["startTimestamp"]?.jsonPrimitive?.content)
        assertEquals(12.346, wire["totalPlayedSeconds"]?.jsonPrimitive?.content?.toDouble())
        assertEquals(1.234, wire["startPositionSeconds"]?.jsonPrimitive?.content?.toDouble())
        assertEquals(13.58, wire["endPositionSeconds"]?.jsonPrimitive?.content?.toDouble())
        assertEquals(181.0, wire["trackLengthSeconds"]?.jsonPrimitive?.content?.toDouble())
        assertNull(wire["changeReason"])
        assertNull(wire["radioSessionId"])
        assertNull(wire["navigationId"])
        assertNull(wire["playbackActionId"])
        assertEquals("b1", wire["batchId"]?.jsonPrimitive?.content)
        assertEquals("true", wire["fromCache"]?.jsonPrimitive?.content)
        assertEquals("true", wire["seek"]?.jsonPrimitive?.content)
        assertEquals("false", wire["pause"]?.jsonPrimitive?.content)
        assertEquals("true", wire["isRepeated"]?.jsonPrimitive?.content)
        assertEquals("false", wire["isLivePlayableIndex"]?.jsonPrimitive?.content)
    }

    @Test
    fun toWireJsonOmitsPlaylistIdUnlessPlaylistContextWithColon() {
        val base = PlayEventPayload(
            playId = "p",
            trackId = "t",
            playlistId = "123:456",
            timestampIso = "2026-10-29T21:00:00.000Z",
            startTimestampIso = "2026-10-29T21:00:00.000Z",
            totalPlayedSeconds = 0.0,
            startPositionSeconds = 0.0,
            endPositionSeconds = 0.0,
            trackLengthSeconds = 100.0,
        )

        assertNull(base.copy(context = "album", contextItem = "123:456").toWireJson()["playlistId"])
        assertNull(base.copy(context = "playlist", contextItem = "no-colon").toWireJson()["playlistId"])
        assertNull(base.copy(context = "playlist", contextItem = null).toWireJson()["playlistId"])
        assertEquals(
            "123:456",
            base.copy(context = "playlist", contextItem = "123:456").toWireJson()["playlistId"]?.jsonPrimitive?.content,
        )
    }

    // ---------- YaMusicApi HTTP Extensions ----------

    @Test
    fun reportPlaysSendsExpectedRequestAndJsonBody() = runTest {
        var captured: HttpRequestData? = null
        val api = mockApi { req ->
            captured = req
            respondOkJson()
        }

        val event = PlayEventPayload(
            playId = "play-42",
            trackId = "999",
            albumId = "555",
            timestampIso = "2026-10-29T21:00:10.000Z",
            startTimestampIso = "2026-10-29T21:00:00.000Z",
            totalPlayedSeconds = 10.0,
            startPositionSeconds = 0.0,
            endPositionSeconds = 10.0,
            trackLengthSeconds = 180.0,
            changeReason = "finish",
            context = "radio",
            contextItem = "user:onyourwave",
            radioSessionId = "rs-1",
        )

        val result = api.reportPlays(listOf(event), clientNowIso = "2026-10-29T21:00:10.500Z")
        assertTrue(result.isSuccess)

        val req = assertNotNull(captured)
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("/plays", req.url.encodedPath)
        assertEquals("2026-10-29T21:00:10.500Z", req.url.parameters["clientNow"])
        assertEquals("OAuth test_token", req.headers[HttpHeaders.Authorization])

        val bodyText = (req.body as TextContent).text
        val root = json.parseToJsonElement(bodyText).jsonObject
        val plays = root["plays"]!!.jsonArray
        assertEquals(1, plays.size)
        val wire = plays[0].jsonObject
        assertEquals("play-42", wire["playId"]?.jsonPrimitive?.content)
        assertEquals("999", wire["trackId"]?.jsonPrimitive?.content)
        assertEquals("finish", wire["changeReason"]?.jsonPrimitive?.content)
        assertEquals("rs-1", wire["radioSessionId"]?.jsonPrimitive?.content)
    }

    @Test
    fun saveStreamProgressSendsQueryParamsWithNoBody() = runTest {
        var captured: HttpRequestData? = null
        val api = mockApi { req ->
            captured = req
            respond(content = "", status = HttpStatusCode.OK)
        }

        val result = api.saveStreamProgress(
            trackId = "pod-77",
            positionSec = 123,
            trackLengthSec = 600,
            finished = false,
            timestampIso = "2026-10-29T21:05:00.000Z",
        )
        assertTrue(result.isSuccess)

        val req = assertNotNull(captured)
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("/streams/progress/save-current", req.url.encodedPath)
        assertEquals("pod-77", req.url.parameters["trackId"])
        assertEquals("123", req.url.parameters["positionSec"])
        assertEquals("600", req.url.parameters["trackLengthSec"])
        assertEquals("false", req.url.parameters["finished"])
        assertEquals("2026-10-29T21:05:00.000Z", req.url.parameters["timestamp"])
        assertTrue(req.body is OutgoingContent.NoContent)
    }

    // ---------- PlayTracker ----------

    @Test
    fun playTrackerTracksPlayedTimeAcrossPauseSeekAndDoubleSpeed() {
        var nowMs = 1_000L
        val tracker = PlayTracker(clockMs = { nowMs }, idGenerator = { "id-1" })
        val track = sampleTrack(durationMs = 120_000L, rememberPosition = false)

        val startEmissions = tracker.onTrackStarted(
            track = track,
            positionMs = 0L,
            paused = false,
            speed = 1.0,
            context = PlayContext.fromSourceTarget("playlist:42:7", isWaveQueue = false),
        )
        assertEquals(1, startEmissions.size)
        val started = startEmissions[0] as TrackedPlayEmission.PlayStarted
        assertNull(started.payload.changeReason)
        assertEquals("42:7", started.payload.playlistId)
        assertEquals("playlist", started.payload.context)

        // Advance 5s at 1x -> +5s played.
        nowMs += 5_000L
        assertTrue(tracker.onProgress(positionMs = 5_000L, speed = 1.0).isEmpty())

        // Pause for 10s -> does not add to playedMs, marks wasPaused.
        assertTrue(tracker.onPausedChanged(paused = true, positionMs = 5_000L).isEmpty())
        nowMs += 10_000L
        assertTrue(tracker.onPausedChanged(paused = false, positionMs = 5_000L).isEmpty())

        // Advance 4s wall time at 2x speed (8s track delta) -> +4s real playedMs.
        nowMs += 4_000L
        assertTrue(tracker.onProgress(positionMs = 13_000L, speed = 2.0).isEmpty())

        // Seek jump (+20s in 1s wall time) -> ignored for playedMs, marks wasSeeked.
        nowMs += 1_000L
        assertTrue(tracker.onProgress(positionMs = 33_000L, speed = 2.0).isEmpty())

        // Buffering stall (0s track delta in 5s wall time) -> ignored for playedMs.
        nowMs += 5_000L
        assertTrue(tracker.onProgress(positionMs = 33_000L, speed = 1.0).isEmpty())

        // End within 2s of duration via IN_PROGRESS -> promoted to FINISH.
        val endEmissions = tracker.onInterrupted(positionMs = 118_500L)
        assertEquals(1, endEmissions.size)
        val ended = endEmissions[0] as TrackedPlayEmission.PlayEnded
        assertEquals("finish", ended.payload.changeReason)
        assertEquals(9.0, ended.payload.totalPlayedSeconds)
        assertTrue(ended.payload.pause)
        assertTrue(ended.payload.seek)
        assertEquals(118.5, ended.payload.endPositionSeconds)
    }

    @Test
    fun playTrackerDefersStartedUntilUnpausedAndEmitsStreamProgressForRememberPosition() {
        var nowMs = 10_000L
        val tracker = PlayTracker(clockMs = { nowMs }, idGenerator = { "id-pod" })
        val podcast = sampleTrack(id = "ep-1", durationMs = 100_000L, rememberPosition = true)

        // Start paused -> PlayStarted is deferred.
        assertTrue(tracker.onTrackStarted(podcast, positionMs = 5_000L, paused = true).isEmpty())

        // Resume -> PlayStarted emitted now.
        nowMs += 3_000L
        val resumed = tracker.onPausedChanged(paused = false, positionMs = 5_000L)
        assertEquals(1, resumed.size)
        assertTrue(resumed[0] is TrackedPlayEmission.PlayStarted)

        // At +29s: no periodic StreamProgress yet.
        nowMs += 29_000L
        assertTrue(tracker.onProgress(positionMs = 34_000L).isEmpty())

        // At +30s: emits periodic StreamProgress.
        nowMs += 1_000L
        val periodic = tracker.onProgress(positionMs = 35_000L)
        assertEquals(1, periodic.size)
        val p1 = periodic[0] as TrackedPlayEmission.StreamProgress
        assertEquals("ep-1", p1.trackId)
        assertEquals(35L, p1.positionSec)
        assertEquals(100L, p1.trackLengthSec)
        assertFalse(p1.finished)

        // Pause emits StreamProgress.
        nowMs += 5_000L
        val paused = tracker.onPausedChanged(paused = true, positionMs = 40_000L)
        assertEquals(1, paused.size)
        val p2 = paused[0] as TrackedPlayEmission.StreamProgress
        assertEquals(40L, p2.positionSec)
        assertFalse(p2.finished)

        // Finish emits PlayEnded + final StreamProgress(finished = true).
        val ended = tracker.onTrackEnded(PlayChangeReason.FINISH, positionMs = 100_000L)
        assertEquals(2, ended.size)
        assertTrue(ended[0] is TrackedPlayEmission.PlayEnded)
        val p3 = ended[1] as TrackedPlayEmission.StreamProgress
        assertEquals(100L, p3.positionSec)
        assertTrue(p3.finished)
    }

    // ---------- DeliveryOutbox & PlayReporter ----------

    @Test
    fun deliveryOutboxDeduplicatesProgressEvictsOldestAndDropsExpired() {
        val outbox = DeliveryOutbox(maxSize = 3, retryTtlMs = 300_000L)

        outbox.enqueue(ReportDelivery.ProgressDelivery("t1", 10, 100, false, "iso1", createdAtMs = 0L), nowMs = 0L)
        outbox.enqueue(ReportDelivery.ProgressDelivery("t2", 20, 100, false, "iso2", createdAtMs = 1_000L), nowMs = 1_000L)
        // Updating t1 replaces older t1 progress instead of duplicating.
        outbox.enqueue(ReportDelivery.ProgressDelivery("t1", 50, 100, false, "iso3", createdAtMs = 2_000L), nowMs = 2_000L)
        assertEquals(2, outbox.size)
        assertEquals(
            50L,
            (outbox.snapshot().last() as ReportDelivery.ProgressDelivery).positionSec,
        )

        // Fill past maxSize (3) -> oldest (t2) is evicted.
        outbox.enqueue(ReportDelivery.ProgressDelivery("t3", 5, 100, false, "iso4", createdAtMs = 3_000L), nowMs = 3_000L)
        outbox.enqueue(ReportDelivery.ProgressDelivery("t4", 6, 100, false, "iso5", createdAtMs = 4_000L), nowMs = 4_000L)
        assertEquals(3, outbox.size)
        assertEquals(
            listOf("t1", "t3", "t4"),
            outbox.snapshot().map { (it as ReportDelivery.ProgressDelivery).trackId },
        )

        // Expire entries older than 300s.
        val removed = outbox.pruneExpired(nowMs = 303_500L)
        assertEquals(2, removed)
        assertEquals(1, outbox.size)
        assertEquals("t4", (outbox.peek() as ReportDelivery.ProgressDelivery).trackId)
    }

    @Test
    fun playReporterRetriesTransientErrorsDrops400And404AndRespectsSafeModeInterval() = runTest {
        var nowMs = 1_000L
        var attempt = 0
        val transport = FakeTransport(
            onReportPlays = { plays, _ ->
                attempt++
                when (plays.first().trackId) {
                    "bad-400" -> Result.failure(IllegalStateException("HTTP 400: bad"))
                    "bad-404" -> Result.failure(IllegalStateException("HTTP 404: not found"))
                    else -> if (attempt <= 2) {
                        Result.failure(IllegalStateException("network timeout"))
                    } else {
                        Result.success(Unit)
                    }
                }
            },
        )
        var safeMode = false
        val reporter = PlayReporter(
            transport = transport,
            scope = this,
            clockMs = { nowMs },
            isSafeMode = { safeMode },
            idGenerator = { "play-retry" },
        )

        // Transient failure -> retries after 5s.
        reporter.onTrackStarted(sampleTrack(id = "good"))
        runCurrent()
        assertEquals(1, transport.playCalls.size)
        assertEquals(1, reporter.outbox.size)

        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(1, transport.playCalls.size)

        // Switch to safe mode: next wait after 2nd failure uses 15s.
        safeMode = true
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, transport.playCalls.size)
        assertEquals(1, reporter.outbox.size)

        advanceTimeBy(14_999L)
        runCurrent()
        assertEquals(2, transport.playCalls.size)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(3, transport.playCalls.size)
        assertEquals(0, reporter.outbox.size)

        // Permanent 400 and 404 are dropped immediately without retry.
        reporter.onTrackStarted(sampleTrack(id = "bad-400"))
        reporter.onTrackStarted(sampleTrack(id = "bad-404"))
        runCurrent()
        assertEquals(0, reporter.outbox.size)
    }

    @Test
    fun playReporterPausesWhenOfflineOrGuardBlockedAndIgnoresWhenSuppressedOrExpired() = runTest {
        var nowMs = 10_000L
        var offline = true
        val guard = ApiProtectionGuard(nowMs = { nowMs })
        val transport = FakeTransport()

        val reporter = PlayReporter(
            transport = transport,
            scope = this,
            protectionGuard = guard,
            clockMs = { nowMs },
            isOffline = { offline },
            idGenerator = { "p-guard" },
        )

        // Offline: enqueued but not sent.
        reporter.onTrackStarted(sampleTrack(id = "t1"))
        runCurrent()
        assertEquals(0, transport.playCalls.size)
        assertEquals(1, reporter.outbox.size)

        // Online, but guard blocked: still not sent.
        offline = false
        guard.restorePersistedCooldown(nowMs + 20_000L, ProtectionEventKind.WaveShadowbanned)
        advanceTimeBy(PlayReporter.RETRY_INTERVAL_MS)
        runCurrent()
        assertEquals(0, transport.playCalls.size)
        assertEquals(1, reporter.outbox.size)

        // Guard cooldown lifted before TTL: delivered!
        nowMs += 25_000L
        advanceTimeBy(PlayReporter.RETRY_INTERVAL_MS)
        runCurrent()
        assertEquals(1, transport.playCalls.size)
        assertEquals(0, reporter.outbox.size)

        // Finish t1 while online so tracker has no active play before the expiration test.
        reporter.onTrackEnded(PlayChangeReason.FINISH, 180_000L)
        runCurrent()
        assertEquals(2, transport.playCalls.size)
        assertEquals(0, reporter.outbox.size)

        // Expired while offline -> dropped without sending.
        offline = true
        reporter.onTrackStarted(sampleTrack(id = "t-exp"))
        runCurrent()
        assertEquals(1, reporter.outbox.size)
        nowMs += DeliveryOutbox.DEFAULT_RETRY_TTL_MS + 1_000L
        offline = false
        advanceTimeBy(PlayReporter.RETRY_INTERVAL_MS)
        runCurrent()
        assertEquals(2, transport.playCalls.size)
        assertEquals(0, reporter.outbox.size)

        // Suppressed (remote/trailer/guest mode) -> ignored completely.
        reporter.setSuppressed(true)
        reporter.onTrackStarted(sampleTrack(id = "t-sup"))
        reporter.onTrackEnded(PlayChangeReason.FINISH, 180_000L)
        runCurrent()
        assertEquals(2, transport.playCalls.size)
        assertEquals(0, reporter.outbox.size)
    }

    @Test
    fun resetAndClearDropsActiveTrackerAndQueuedOutboxEntriesOnLogout() = runTest {
        var nowMs = 50_000L
        var offline = true
        val transport = FakeTransport()
        val reporter = PlayReporter(
            transport = transport,
            scope = this,
            clockMs = { nowMs },
            isOffline = { offline },
            idGenerator = { "p-logout" },
        )

        reporter.onTrackStarted(sampleTrack(id = "t-user-a"))
        runCurrent()
        assertEquals(1, reporter.outbox.size)
        assertNotNull(reporter.snapshot())

        // Logout: resetAndClear wipes both tracker and outbox so nothing leaks to next account
        reporter.resetAndClear()
        assertEquals(null, reporter.snapshot())
        assertEquals(0, reporter.outbox.size)

        offline = false
        reporter.flushNow()
        runCurrent()
        assertEquals(0, transport.playCalls.size)
    }
}
