package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BpmTracker
import com.yawave.app.audio.DjColorFilterType
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjLimiterMode
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTempoSyncMode
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.DjVolumeCurve
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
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
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DjSettingsPersistenceTest {

    private class FakeSettingsStorage(initial: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        var stored: PersistedSettings = initial
        override fun load(): PersistedSettings = stored
        override fun save(settings: PersistedSettings) {
            stored = settings
        }
    }

    private class RecordingAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        data class CrossfadeCall(
            val url: String,
            val durationSec: Float,
            val djMode: Boolean,
            val djSettings: DjMixSettings?,
            val seekToSec: Float,
            val outgoingBpm: Float?,
        )

        val crossfades = mutableListOf<CrossfadeCall>()
        val djSettingsUpdates = mutableListOf<Pair<DjMixSettings, Boolean>>()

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
            crossfades += CrossfadeCall(
                url = url,
                durationSec = durationSec,
                djMode = djMode,
                djSettings = djSettings,
                seekToSec = seekToSec,
                outgoingBpm = outgoingBpm,
            )
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Playing,
                positionSec = seekToSec,
                durationSec = 180f,
                audioCodec = "mp3",
            )
        }

        override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
            djSettingsUpdates += settings to enabled
        }

        override fun play() = Unit
        override fun pause() = Unit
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
        return YaMusicApi(HttpClient(engine))
    }

    @Test
    fun jsonRoundTripPreservesV2DjMixSettings() {
        val v2Settings = DjMixSettings.forPreset(DjPreset.DnB, DjEngineVersion.V2).copy(
            preset = DjPreset.Custom,
            durationSec = 16f,
            earlyOutroOffsetSec = 3.5f,
            cueInSkipSec = 5f,
            minTrackLengthSec = 60,
            smartOutroTrim = false,
            mixOnManualSkip = true,
            manualSkipDurationSec = 4.5f,
            transitionStyle = DjTransitionStyle.EchoWash,
            volumeCurve = DjVolumeCurve.SCurve,
            curveTension = -0.35f,
            overlapRatio = 0.75f,
            lowCrossHz = 280,
            highCrossHz = 4100,
            bassSwapPoint = 0.62f,
            bassSwapWidth = 0.22f,
            bassKillDb = -54f,
            midDuckDepth = 0.45f,
            highBlend = 0.70f,
            filterOrder24Db = false,
            filterType = DjColorFilterType.BandpassWash,
            filterResonanceQ = 2.4f,
            filterSweepDepth = 0.80f,
            echoTailEnabled = true,
            echoDelayMs = 360,
            echoFeedback = 0.52f,
            echoWetMix = 0.48f,
            vinylBrakeDepth = 0.65f,
            beatQuantizeSwap = false,
            tempoSyncMode = DjTempoSyncMode.RampBack,
            maxPitchShiftPct = 9f,
            keyLock = false,
            autoGainMatch = false,
            limiterMode = DjLimiterMode.ClubHard,
            limiterCeilingDb = -0.8f,
        )
        val original = PersistedSettings(
            djMix = true,
            djSettings = v2Settings,
        )

        val encoded = PersistedSettings.encode(original)
        val decoded = PersistedSettings.decodeOrDefault(encoded)

        assertTrue(decoded.djMix)
        assertEquals(v2Settings, decoded.djSettings)
    }

    @Test
    fun legacyJsonWithoutDjSettingsDefaultsToV1AndPreservesDjMix() {
        val legacyJson = """
            {
              "volume": 0.75,
              "djMix": true,
              "crossfade": false,
              "lang": "en"
            }
        """.trimIndent()

        val decoded = PersistedSettings.decodeOrDefault(legacyJson)

        assertTrue(decoded.djMix)
        assertFalse(decoded.crossfade)
        assertEquals(0.75f, decoded.volume)
        assertEquals("en", decoded.lang)
        assertEquals(DjEngineVersion.V1, decoded.djSettings.engineVersion)
        assertEquals(DjMixSettings(), decoded.djSettings)
    }

    @Test
    fun outOfRangeValuesInJsonGetSanitized() {
        val dirtyJson = """
            {
              "djMix": true,
              "djSettings": {
                "engineVersion": "V2",
                "preset": "Mashup",
                "durationSec": 250.0,
                "earlyOutroOffsetSec": -10.0,
                "cueInSkipSec": 99.0,
                "minTrackLengthSec": 5,
                "manualSkipDurationSec": 0.1,
                "curveTension": 5.0,
                "overlapRatio": 0.05,
                "lowCrossHz": 900,
                "highCrossHz": 500,
                "bassSwapPoint": 0.01,
                "bassSwapWidth": 0.99,
                "bassKillDb": -120.0,
                "midDuckDepth": 2.0,
                "highBlend": -0.5,
                "filterResonanceQ": 25.0,
                "filterSweepDepth": 2.0,
                "echoDelayMs": 20,
                "echoFeedback": 0.99,
                "echoWetMix": 0.01,
                "vinylBrakeDepth": -1.0,
                "maxPitchShiftPct": 30.0,
                "limiterCeilingDb": 2.0
              }
            }
        """.trimIndent()

        val decoded = PersistedSettings.decodeOrDefault(dirtyJson)
        val dj = decoded.djSettings

        assertEquals(DjEngineVersion.V2, dj.engineVersion)
        assertEquals(DjPreset.Mashup, dj.preset)
        assertEquals(32f, dj.durationSec)
        assertEquals(0f, dj.earlyOutroOffsetSec)
        assertEquals(20f, dj.cueInSkipSec)
        assertEquals(15, dj.minTrackLengthSec)
        assertEquals(1f, dj.manualSkipDurationSec)
        assertEquals(1f, dj.curveTension)
        assertEquals(0.3f, dj.overlapRatio)
        assertEquals(450, dj.lowCrossHz)
        assertEquals(2000, dj.highCrossHz)
        assertTrue(dj.highCrossHz >= dj.lowCrossHz + 600)
        assertEquals(0.15f, dj.bassSwapPoint)
        assertEquals(0.40f, dj.bassSwapWidth)
        assertEquals(-60f, dj.bassKillDb)
        assertEquals(0.70f, dj.midDuckDepth)
        assertEquals(0f, dj.highBlend)
        assertEquals(5.0f, dj.filterResonanceQ)
        assertEquals(1.0f, dj.filterSweepDepth)
        assertEquals(120, dj.echoDelayMs)
        assertEquals(0.75f, dj.echoFeedback)
        assertEquals(0.10f, dj.echoWetMix)
        assertEquals(0f, dj.vinylBrakeDepth)
        assertEquals(12f, dj.maxPitchShiftPct)
        assertEquals(0.0f, dj.limiterCeilingDb)
    }

    @Test
    fun settingsControllerSyncsBeatCapturePresetsAndAutoCustomTransition() = runTest {
        val api = mockApi(StandardTestDispatcher(testScheduler))
        val storage = FakeSettingsStorage(
            PersistedSettings(
                playerBeatPulse = false,
                waveAuraPulse = false,
                djMix = false,
                djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
            ),
        )
        val player = RecordingAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            audioPlayer = player,
            settingsStorage = storage,
        )
        try {
            assertFalse(BassMeterBus.captureEnabled)

            store.setDjMix(true)
            // V1 does not require audio analysis
            assertFalse(BassMeterBus.captureEnabled)
            assertTrue(store.state.value.djMix)

            // Switching to V2 enables audio analysis capture
            store.setDjEngineVersion(DjEngineVersion.V2)
            assertTrue(BassMeterBus.captureEnabled)
            assertEquals(DjEngineVersion.V2, store.state.value.djSettings.engineVersion)

            // Applying Chill preset turns off beatQuantizeSwap & tempoSyncMode while keeping smartOutroTrim & autoGainMatch
            store.applyDjPreset(DjPreset.Chill)
            assertEquals(DjPreset.Chill, store.state.value.djSettings.preset)
            assertFalse(store.state.value.djSettings.beatQuantizeSwap)
            assertEquals(DjTempoSyncMode.Off, store.state.value.djSettings.tempoSyncMode)
            assertTrue(store.state.value.djSettings.smartOutroTrim)
            assertTrue(store.state.value.djSettings.autoGainMatch)
            assertTrue(store.state.value.djSettings.requiresAudioAnalysis())
            assertTrue(BassMeterBus.captureEnabled)

            // Disabling all 4 analysis flags turns off analysis capture and flips preset to Custom
            store.updateDjSettings {
                it.copy(
                    beatQuantizeSwap = false,
                    tempoSyncMode = DjTempoSyncMode.Off,
                    smartOutroTrim = false,
                    autoGainMatch = false,
                )
            }
            assertEquals(DjPreset.Custom, store.state.value.djSettings.preset)
            assertFalse(store.state.value.djSettings.requiresAudioAnalysis())
            assertFalse(BassMeterBus.captureEnabled)

            // Mutating a tuning field automatically keeps preset as Custom
            store.updateDjSettings { it.copy(durationSec = 18f) }
            assertEquals(DjPreset.Custom, store.state.value.djSettings.preset)
            assertEquals(18f, store.state.value.djSettings.durationSec)

            // Reset restores Club preset preserving engineVersion V2
            store.resetDjSettings()
            assertEquals(DjPreset.Club, store.state.value.djSettings.preset)
            assertEquals(DjEngineVersion.V2, store.state.value.djSettings.engineVersion)
            assertTrue(BassMeterBus.captureEnabled)
            assertEquals(DjPreset.Club, storage.stored.djSettings.preset)

            // Enabling crossfade disables djMix and turns off analysis capture
            store.setCrossfade(true)
            assertTrue(store.state.value.crossfade)
            assertFalse(store.state.value.djMix)
            assertFalse(BassMeterBus.captureEnabled)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun v2AutoTriggerAndManualSkipThreadDjSettingsAndCueIn() = runTest {
        val api = mockApi(StandardTestDispatcher(testScheduler))
        val v2Settings = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2).copy(
            durationSec = 10f,
            earlyOutroOffsetSec = 2f,
            cueInSkipSec = 6f,
            minTrackLengthSec = 30,
            mixOnManualSkip = true,
            manualSkipDurationSec = 4f,
        )
        val storage = FakeSettingsStorage(
            PersistedSettings(
                djMix = true,
                djSettings = v2Settings,
            ),
        )
        val player = RecordingAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            audioPlayer = player,
            settingsStorage = storage,
        )
        try {
            val tracks = listOf(
                Track(id = "1", title = "One", artists = "A", durationMs = 180_000L),
                Track(id = "2", title = "Two", artists = "B", durationMs = 180_000L),
                Track(id = "3", title = "Three", artists = "C", durationMs = 20_000L),
            )
            store.playQueue(tracks, 0)
            runCurrent()

            // Feed BpmTracker into DjTelemetryBus with 120 BPM beat impulses (500ms IOI)
            val tracker = BpmTracker()
            for (i in 0 until 18) {
                val isBeat = i % 2 == 0
                tracker.onBandEnergy(
                    rmsLow = if (isBeat) 0.9f else 0.05f,
                    rmsMid = if (isBeat) 0.4f else 0.05f,
                    flux = if (isBeat) 1.0f else 0.0f,
                    timestampMs = i * 250L,
                )
            }
            DjTelemetryBus.updateFromTracker(tracker)
            assertTrue(DjTelemetryBus.detectedBpm > 0f)
            assertTrue(DjTelemetryBus.bpmConfidence >= 0.35f)

            // Auto-trigger at remaining = 12f <= durationSec (10) + earlyOffset (2)
            player.emitPosition(positionSec = 168f, durationSec = 180f)
            runCurrent()

            assertEquals(1, player.crossfades.size)
            val autoCall = player.crossfades[0]
            assertTrue(autoCall.djMode)
            assertEquals(10f, autoCall.durationSec)
            assertEquals(6f, autoCall.seekToSec)
            assertNotNull(autoCall.djSettings)
            assertEquals(DjEngineVersion.V2, autoCall.djSettings.engineVersion)
            assertTrue((autoCall.outgoingBpm ?: 0f) > 0f)

            // Manual skip to short track (durationMs = 20_000L -> cueIn capped by (20 - 4 - 5) = 11 and 20*0.25 = 5f)
            store.nextTrack()
            runCurrent()
            assertEquals(2, player.crossfades.size)
            val skipCall = player.crossfades[1]
            assertTrue(skipCall.djMode)
            assertEquals(4f, skipCall.durationSec)
            assertEquals(5f, skipCall.seekToSec)
        } finally {
            DjTelemetryBus.resetTrack()
            store.release()
            api.close()
        }
    }

    @Test
    fun corruptedJsonWithBothCrossfadeAndDjMixNormalizesMutuallyExclusive() {
        val decoded = PersistedSettings.decodeOrDefault("""{"crossfade":true,"djMix":true}""")
        assertTrue(decoded.djMix)
        assertFalse(decoded.crossfade)
    }
}
