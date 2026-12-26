package com.yawave.app.ui.shell

import androidx.compose.ui.graphics.Color
import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.PersistedSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class MixTransitionOverlayTest {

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

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 180f,
                audioCodec = "mp3",
            )
        }

        override fun crossfadeTo(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            durationSec: Float,
            djMode: Boolean,
            djSettings: DjMixSettings,
            seekToSec: Float,
            outgoingBpm: Float?,
        ) {
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Playing,
                positionSec = seekToSec,
                durationSec = 180f,
                audioCodec = "mp3",
            )
        }

        override fun play() {
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }

        override fun stop() {
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            _state.update { it.copy(positionSec = positionSec) }
        }

        override fun setVolume(volume: Float) = Unit
        override fun setMuted(muted: Boolean) = Unit
        override fun release() = Unit

        fun emitPosition(positionSec: Float, durationSec: Float = 180f) {
            _state.update {
                it.copy(
                    status = PlaybackStatus.Playing,
                    positionSec = positionSec,
                    durationSec = durationSec,
                )
            }
        }
    }

    private fun mockApi(dispatcher: CoroutineDispatcher): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { req ->
                val path = req.url.encodedPath
                val body = when {
                    path.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}"""
                    }
                    path.contains("/download-info") -> """{"result":[]}"""
                    else -> """{"result":{}}"""
                }
                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    @Test
    fun mixVisualEnvelopeBoundsAndMonotonicity() {
        assertEquals(0f, mixVisualEnvelope(-0.5f))
        assertEquals(0f, mixVisualEnvelope(0f))
        assertEquals(0f, mixVisualEnvelope(1f))
        assertEquals(0f, mixVisualEnvelope(1.25f))
        assertEquals(0f, mixVisualEnvelope(Float.NaN))
        assertEquals(0f, mixVisualEnvelope(Float.POSITIVE_INFINITY))
        assertEquals(0f, mixVisualEnvelope(Float.NEGATIVE_INFINITY))

        // Monotonic ramp-in over 0f..0.12f
        var prevIn = 0f
        for (i in 1..12) {
            val p = i * 0.01f
            val env = mixVisualEnvelope(p)
            assertTrue(env.isFinite(), "Envelope must be finite at $p")
            assertTrue(env in 0f..1f, "Envelope out of bounds at $p: $env")
            assertTrue(env >= prevIn, "Expected monotonic ramp-in at $p: $env < $prevIn")
            prevIn = env
        }
        assertEquals(1f, mixVisualEnvelope(0.12f))

        // Plateau 1f across 0.12f..0.82f
        for (p in listOf(0.12f, 0.25f, 0.50f, 0.70f, 0.82f)) {
            assertEquals(1f, mixVisualEnvelope(p), "Expected plateau 1f at $p")
        }

        // Monotonic ramp-out over 0.82f..1f
        var prevOut = 1f
        for (i in 83..100) {
            val p = i * 0.01f
            val env = mixVisualEnvelope(p)
            assertTrue(env.isFinite(), "Envelope must be finite at $p")
            assertTrue(env in 0f..1f, "Envelope out of bounds at $p: $env")
            assertTrue(env <= prevOut, "Expected monotonic ramp-out at $p: $env > $prevOut")
            prevOut = env
        }
        assertEquals(0f, mixVisualEnvelope(1f))
    }

    @Test
    fun resolveMixPairColorsHandlesBothSingleAndNullFallbacks() {
        val defaultAccent = Color(0xFF2ED8C3)
        val warmRed = RgbColor(235, 65, 50)
        val deepBlue = RgbColor(30, 90, 230)

        for (isDark in listOf(true, false)) {
            // Both colors provided -> distinct hues preserved
            val (bothOut, bothIn) = resolveMixPairColors(warmRed, deepBlue, isDark, defaultAccent)
            assertNotEquals(bothOut, bothIn)
            assertTrue(bothOut.red > bothOut.blue, "Outgoing warm red expected red > blue in isDark=$isDark")
            assertTrue(bothIn.blue > bothIn.red, "Incoming deep blue expected blue > red in isDark=$isDark")

            // Single outgoing color provided, incoming null -> uses defaultAccent for incoming
            val (singleOut, fallbackIn) = resolveMixPairColors(warmRed, null, isDark, defaultAccent)
            assertEquals(bothOut, singleOut)
            assertEquals(defaultAccent, fallbackIn)

            // Single incoming color provided, outgoing null -> uses distinct warm fallback for outgoing
            val (fallbackOut, singleIn) = resolveMixPairColors(null, deepBlue, isDark, defaultAccent)
            assertEquals(bothIn, singleIn)
            assertNotEquals(fallbackOut, singleIn)
            assertTrue(fallbackOut.alpha == 1f)

            // Both null -> distinct fallbacks
            val (nullOut, nullIn) = resolveMixPairColors(null, null, isDark, defaultAccent)
            assertNotEquals(nullOut, nullIn)
            assertEquals(defaultAccent, nullIn)
            assertTrue(abs(nullOut.red - nullIn.red) > 0.1f || abs(nullOut.blue - nullIn.blue) > 0.1f)
        }
    }

    @Test
    fun persistedSettingsRoundTripMixTransitionAnimation() {
        assertTrue(PersistedSettings().mixTransitionAnimation)

        val encoded = PersistedSettings.encode(PersistedSettings(mixTransitionAnimation = false))
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertFalse(decoded.mixTransitionAnimation)

        val legacyDecoded = PersistedSettings.decodeOrDefault("""{"volume":0.8}""")
        assertTrue(legacyDecoded.mixTransitionAnimation)
    }

    @Test
    fun appStoreLifecyclePopulatesUpdatesAndClearsActiveMixVisual() = runTest {
        val api = mockApi(StandardTestDispatcher(testScheduler))
        val storage = FakeSettingsStorage(
            PersistedSettings(
                crossfade = true,
                crossfadeSecs = 5,
                mixTransitionAnimation = true,
            ),
        )
        val player = FakeAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            audioPlayer = player,
            settingsStorage = storage,
        )
        try {
            val outColor = RgbColor(240, 80, 60)
            val inColor = RgbColor(40, 140, 245)
            val tracks = listOf(
                Track(id = "t1", title = "One", artists = "A", durationMs = 180_000L, color = outColor),
                Track(id = "t2", title = "Two", artists = "B", durationMs = 180_000L, color = inColor),
                Track(id = "t3", title = "Three", artists = "C", durationMs = 180_000L, color = RgbColor(80, 210, 110)),
            )

            store.playQueue(tracks, 0)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Trigger regular crossfade at remaining = 4s <= 5s
            player.emitPosition(positionSec = 176f, durationSec = 180f)
            runCurrent()

            val active = store.state.value.activeMixVisual
            assertNotNull(active)
            assertEquals(outColor, active.outgoingColor)
            assertEquals(inColor, active.incomingColor)
            assertEquals(5_000L, active.durationMs)
            assertFalse(active.isDjMix)

            // Seeking cancels the transition visual
            store.seekTo(0.25f)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Enable DJ mix with manual skip and verify isDjMix = true & dual colors
            store.setDjMix(true)
            store.updateDjSettings {
                DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2).copy(
                    mixOnManualSkip = true,
                    manualSkipDurationSec = 4f,
                    cueInSkipSec = 0f,
                )
            }
            store.nextTrack()
            runCurrent()

            val djActive = store.state.value.activeMixVisual
            assertNotNull(djActive)
            assertEquals(inColor, djActive.outgoingColor)
            assertEquals(RgbColor(80, 210, 110), djActive.incomingColor)
            assertEquals(4_000L, djActive.durationMs)
            assertTrue(djActive.isDjMix)

            // Pause clears activeMixVisual
            store.pause()
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Trigger again, then verify stopPlayback clears it
            store.togglePlayPause()
            runCurrent()
            store.selectQueueIndex(0)
            runCurrent()
            val afterSelect = store.state.value.activeMixVisual
            assertNotNull(afterSelect)
            store.stopPlayback()
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Resume playback and trigger again, then verify turning setMixTransitionAnimation(false) clears & persists
            store.play()
            runCurrent()
            store.selectQueueIndex(1)
            runCurrent()
            assertNotNull(store.state.value.activeMixVisual)
            store.setMixTransitionAnimation(false)
            runCurrent()
            assertFalse(store.state.value.mixTransitionAnimation)
            assertFalse(storage.stored.mixTransitionAnimation)
            assertNull(store.state.value.activeMixVisual)

            // When disabled, subsequent crossfades do not populate activeMixVisual
            store.selectQueueIndex(2)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Re-enable and verify auto-clear timeout clears activeMixVisual after durationMs + 150L
            store.setMixTransitionAnimation(true)
            assertTrue(storage.stored.mixTransitionAnimation)
            store.selectQueueIndex(0)
            runCurrent()
            val timedVisual = store.state.value.activeMixVisual
            assertNotNull(timedVisual)
            advanceTimeBy(timedVisual.durationMs + 200L)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)
        } finally {
            DjTelemetryBus.resetTrack()
            store.release()
            api.close()
        }
    }

    @Test
    fun leadInStartsSmoothlyOnOutgoingTrackAndContinuesSeamlesslyAcrossSwitch() = runTest {
        val api = mockApi(StandardTestDispatcher(testScheduler))
        val storage = FakeSettingsStorage(
            PersistedSettings(
                crossfade = true,
                crossfadeSecs = 5,
                mixTransitionAnimation = true,
            ),
        )
        val player = FakeAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            audioPlayer = player,
            settingsStorage = storage,
        )
        try {
            val outColor = RgbColor(240, 80, 60)
            val inColor = RgbColor(40, 140, 245)
            val tracks = listOf(
                Track(id = "t1", title = "One", artists = "A", durationMs = 180_000L, color = outColor),
                Track(id = "t2", title = "Two", artists = "B", durationMs = 180_000L, color = inColor),
            )

            store.playQueue(tracks, 0)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Well before the transition (15s left before 175s mixOutSec): no visual yet
            player.emitPosition(positionSec = 160f, durationSec = 180f)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)

            // Inside the 3.5s lead-in window on Track A (2.5s before 175s): lead-in starts smoothly
            player.emitPosition(positionSec = 172.5f, durationSec = 180f)
            runCurrent()
            val leadIn = store.state.value.activeMixVisual
            assertNotNull(leadIn)
            assertTrue(leadIn.isLeadIn)
            assertEquals("t1", store.state.value.player.currentTrack?.id)
            assertEquals("t1", leadIn.outgoingTrackId)
            assertEquals("t2", leadIn.incomingTrackId)
            assertEquals(outColor, leadIn.outgoingColor)
            assertEquals(inColor, leadIn.incomingColor)
            assertTrue(leadIn.durationMs >= 7_000L)

            // Crossing into the actual crossfade at 175.2s continues the SAME visual without restarting
            player.emitPosition(positionSec = 175.2f, durationSec = 180f)
            runCurrent()
            val continued = store.state.value.activeMixVisual
            assertNotNull(continued)
            assertEquals("t2", store.state.value.player.currentTrack?.id)
            assertFalse(continued.isLeadIn)
            assertEquals(leadIn.id, continued.id)
            assertEquals(leadIn.startedAtMs, continued.startedAtMs)
            assertEquals(outColor, continued.outgoingColor)
            assertEquals(inColor, continued.incomingColor)

            // Auto-clears after the remaining 5s crossfade completes
            advanceTimeBy(5_200L)
            runCurrent()
            assertNull(store.state.value.activeMixVisual)
        } finally {
            DjTelemetryBus.resetTrack()
            store.release()
            api.close()
        }
    }

    @Test
    fun mixWavefrontPositionBoundsMonotonicityAndNonFiniteSafety() {
        assertEquals(0f, mixWavefrontPosition(-0.5f))
        assertEquals(0f, mixWavefrontPosition(0f))
        assertEquals(0f, mixWavefrontPosition(Float.NaN))
        assertEquals(0f, mixWavefrontPosition(Float.NEGATIVE_INFINITY))
        assertEquals(1f, mixWavefrontPosition(1f))
        assertEquals(1f, mixWavefrontPosition(1.5f))
        assertEquals(1f, mixWavefrontPosition(Float.POSITIVE_INFINITY))
        assertTrue(abs(mixWavefrontPosition(0.5f) - 0.5f) < 1e-5f)

        var prev = 0f
        for (i in 1..50) {
            val p = i / 50f
            val pos = mixWavefrontPosition(p)
            assertTrue(pos.isFinite(), "Wavefront position must be finite at $p")
            assertTrue(pos in 0f..1f, "Wavefront position out of bounds at $p: $pos")
            assertTrue(pos >= prev, "Expected monotonic wavefront at $p: $pos < $prev")
            prev = pos
        }
        assertEquals(1f, prev)
    }

    @Test
    fun mixShockwaveProgressWindowBoundsAndSafety() {
        for (p in listOf(-1f, 0f, 0.25f, 0.38f, 0.86f, 1f, 1.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, mixShockwaveProgress(p), "Expected 0f outside shockwave window at $p")
        }

        var prev = 0f
        for (i in 39..85) {
            val p = i / 100f
            val shock = mixShockwaveProgress(p)
            assertTrue(shock.isFinite(), "Shockwave progress must be finite at $p")
            assertTrue(shock > 0f && shock < 1f, "Expected shockwave in (0, 1) at $p, got $shock")
            assertTrue(shock >= prev, "Expected monotonic shockwave expansion at $p: $shock < $prev")
            prev = shock
        }
    }

    @Test
    fun mixFusionIntensityPeakSafetyAndStyleDifferentiation() {
        for (p in listOf(-0.2f, 0f, 1f, 1.4f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, mixFusionIntensity(p, isDjMix = true, djStyle = DjTransitionStyle.DropSlam))
            assertEquals(0f, mixFusionIntensity(p, isDjMix = false, djStyle = null))
        }

        val allStyles = listOf<DjTransitionStyle?>(null) + DjTransitionStyle.entries
        for (style in allStyles) {
            for (isDj in listOf(false, true)) {
                for (i in 0..20) {
                    val p = i / 20f
                    val value = mixFusionIntensity(p, isDjMix = isDj, djStyle = style)
                    assertTrue(value.isFinite(), "Fusion intensity must be finite for style=$style isDj=$isDj p=$p")
                    assertTrue(value in 0f..1f, "Fusion intensity out of [0,1] for style=$style isDj=$isDj p=$p: $value")
                }
                val mid = mixFusionIntensity(0.5f, isDjMix = isDj, djStyle = style)
                val early = mixFusionIntensity(0.2f, isDjMix = isDj, djStyle = style)
                val late = mixFusionIntensity(0.8f, isDjMix = isDj, djStyle = style)
                assertTrue(mid > early && mid > late, "Expected midpoint peak for style=$style isDj=$isDj")
            }
        }

        // Midpoint intensity hierarchy: DropSlam > BassSwap > HybridClub > classic crossfade
        val dropMid = mixFusionIntensity(0.5f, isDjMix = true, djStyle = DjTransitionStyle.DropSlam)
        val bassMid = mixFusionIntensity(0.5f, isDjMix = true, djStyle = DjTransitionStyle.BassSwap)
        val hybridMid = mixFusionIntensity(0.5f, isDjMix = true, djStyle = DjTransitionStyle.HybridClub)
        val crossfadeMid = mixFusionIntensity(0.5f, isDjMix = false, djStyle = null)
        assertTrue(dropMid > bassMid, "Expected DropSlam ($dropMid) > BassSwap ($bassMid)")
        assertTrue(bassMid > hybridMid, "Expected BassSwap ($bassMid) > HybridClub ($hybridMid)")
        assertTrue(hybridMid > crossfadeMid, "Expected HybridClub ($hybridMid) > crossfade ($crossfadeMid)")

        // EchoWash sustains a wider tail than sharp DropSlam
        val echoEarly = mixFusionIntensity(0.25f, isDjMix = true, djStyle = DjTransitionStyle.EchoWash)
        val dropEarly = mixFusionIntensity(0.25f, isDjMix = true, djStyle = DjTransitionStyle.DropSlam)
        val echoLate = mixFusionIntensity(0.75f, isDjMix = true, djStyle = DjTransitionStyle.EchoWash)
        val dropLate = mixFusionIntensity(0.75f, isDjMix = true, djStyle = DjTransitionStyle.DropSlam)
        assertTrue(echoEarly > dropEarly, "Expected EchoWash early tail ($echoEarly) > DropSlam ($dropEarly)")
        assertTrue(echoLate > dropLate, "Expected EchoWash late tail ($echoLate) > DropSlam ($dropLate)")
    }
}
