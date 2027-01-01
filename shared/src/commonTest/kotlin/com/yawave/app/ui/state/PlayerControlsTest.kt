package com.yawave.app.ui.state

import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.DEFAULT_MISSING_R128_FALLBACK_DB
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.audio.computeTrackNormalizationGainDb
import com.yawave.app.audio.dbToLinearGain
import com.yawave.app.audio.resolveEffectiveNormalizationGainDb
import com.yawave.app.audio.volumeToGain
import com.yawave.app.createMediaPlaybackControlHandler
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.OfflinePendingTrack
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import kotlinx.serialization.json.Json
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerControlsTest {

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        val loadedUrls = mutableListOf<String>()
        val seeks = mutableListOf<Float>()
        var playCalls = 0
        var pauseCalls = 0
        var stopCalls = 0
        var lastVolume = 0.8f
        var lastNormalizeVolume = false
        var lastNormalizationGainDb = 0f
        var lastEq = AudioEqSettings()
        var lastMuted = false

        var simulateFakeFlacCodec: String? = null

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadedUrls += url
            val fakeCodec = simulateFakeFlacCodec
            if (expectFlac && fakeCodec != null) {
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    audioCodec = fakeCodec,
                    error = "Вместо FLAC получен кодек $fakeCodec",
                )
                return
            }
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 100f,
                audioCodec = if (expectFlac) "flac" else "mp3",
            )
        }

        override fun play() {
            playCalls++
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            pauseCalls++
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }

        override fun stop() {
            stopCalls++
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            seeks += positionSec
            _state.update { it.copy(positionSec = positionSec) }
        }

        override fun setVolume(volume: Float) {
            lastVolume = volume
        }

        override fun setNormalizeVolume(enabled: Boolean) {
            lastNormalizeVolume = enabled
        }

        override fun setTrackNormalizationGainDb(gainDb: Float) {
            lastNormalizationGainDb = gainDb
        }

        override fun setEqualizer(settings: AudioEqSettings) {
            lastEq = settings
        }

        override fun setMuted(muted: Boolean) {
            lastMuted = muted
        }

        override fun release() = Unit

        fun emitPosition(sec: Float) {
            _state.update { it.copy(positionSec = sec) }
        }

        fun emitEnded() {
            _state.update { it.copy(status = PlaybackStatus.Ended, positionSec = it.durationSec) }
        }
    }

    private fun mockStreamApi(dispatcher: CoroutineDispatcher, beforeStream: suspend () -> Unit = {}): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { req ->
                val path = req.url.encodedPath

                val body = when {
                    path.endsWith("/get-file-info") -> {
                        beforeStream()
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"flac-mp4","url":"https://cdn.example/track-$trackId.flac"}}}"""
                    }
                    path.contains("/download-info") -> {
                        """{"result":[]}"""
                    }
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

    private fun sampleTrack(id: String, durationMs: Long = 100_000L): Track =
        Track(id = id, title = "Track $id", artists = "Artist $id", durationMs = durationMs)

    private suspend fun waitForCondition(predicate: () -> Boolean) {
        repeat(50) {
            if (predicate()) return
            withContext(Dispatchers.Default) { delay(10L) }
        }
    }

    @Test
    fun stopReleasesAudioIgnoresLateEventsAndRestartsTheSameTrackFromZero() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        try {
            val queue = listOf(sampleTrack("31"), sampleTrack("32"), sampleTrack("33"))
            store.playQueue(queue, 1)
            runCurrent()
            assertEquals(1, fake.loadedUrls.size)
            fake.emitPosition(20f)
            runCurrent()
            assertEquals(20f, store.playbackPositionSec.value)
            val stops = fake.stopCalls

            store.stopPlayback()
            runCurrent()
            assertEquals(stops + 1, fake.stopCalls)
            assertEquals(PlaybackStatus.Idle, fake.state.value.status)
            assertTrue(fake.seeks.isEmpty())
            fake.emitEnded()
            runCurrent()
            val stopped = store.state.value.player
            assertFalse(stopped.isPlaying)
            assertEquals(0f, stopped.positionSec)
            assertEquals(queue, stopped.queue)
            assertEquals(1, stopped.index)
            assertEquals(1, fake.loadedUrls.size)

            store.play()
            runCurrent()
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(0f, store.state.value.player.positionSec)
            assertEquals(List(2) { "https://cdn.example/track-32.flac" }, fake.loadedUrls)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun stopWhileResolvingStreamCancelsPendingLoadAndSeek() = runTest {
        val requested = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val api = mockStreamApi(StandardTestDispatcher(testScheduler)) {
            requested.complete(Unit)
            response.await()
        }
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        try {
            store.playQueue(listOf(sampleTrack("41")))
            runCurrent()
            assertTrue(requested.isCompleted)
            store.seekTo(0.5f)
            store.stopPlayback()
            response.complete(Unit)
            runCurrent()
            assertTrue(fake.loadedUrls.isEmpty())
            assertFalse(store.state.value.player.isPlaying)
            assertEquals(0f, store.state.value.player.positionSec)

            store.play()
            runCurrent()
            assertEquals(1, fake.loadedUrls.size)
            assertTrue(fake.seeks.isEmpty())
        } finally {
            response.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun stopIgnoresPendingPlaylistAndAllowsANewPlaybackRequest() = runTest {
        val requested = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val body = if (req.url.encodedPath.endsWith("/users/42/playlists/1001")) {
                    requested.complete(Unit)
                    response.await()
                    """{"result":{"uid":42,"kind":1001,"title":"Late playlist",
                        "tracks":[{"track":{"id":"62","title":"Late track","durationMs":100000}}]}}"""
                } else {
                    """{"result":{}}"""
                }
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(api = api, scope = backgroundScope)
        try {
            val original = listOf(sampleTrack("61"))
            store.playQueue(original)
            store.playTarget("playlist:42:1001")
            runCurrent()
            assertTrue(requested.isCompleted)
            assertTrue(store.state.value.player.isPlaying)

            store.stopPlayback()
            response.complete(Unit)
            runCurrent()
            assertFalse(store.state.value.player.isPlaying)
            assertEquals(original, store.state.value.player.queue)

            store.playTarget("playlist:42:1001")
            runCurrent()
            assertTrue(store.state.value.player.isPlaying)
            assertEquals("62", store.state.value.player.currentTrack?.id)
        } finally {
            response.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun stopCancelsWaveBeforeTheFirstTrackArrives() = runTest {
        val requested = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                requested.complete(Unit)
                response.await()
                respond(
                    """{"radioSessionId":"s1","sequence":[{"track":{"id":"51","title":"Late track"}}]}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        try {
            store.playWave()
            runCurrent()
            assertTrue(requested.isCompleted)
            assertTrue(store.state.value.wave.loading)
            store.stopPlayback()
            response.complete(Unit)
            runCurrent()
            assertFalse(store.state.value.wave.loading)
            assertFalse(store.state.value.player.isPlaying)
            assertTrue(store.state.value.player.queue.isEmpty())
            assertTrue(fake.loadedUrls.isEmpty())
        } finally {
            response.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun playPauseSeekVolumeAndMuteDriveAudioPlayer() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        val t1 = sampleTrack("10", durationMs = 100_000L)

        store.playQueue(listOf(t1), 0)
        runCurrent()
        waitForCondition { fake.loadedUrls.isNotEmpty() }
        runCurrent()

        assertEquals(listOf("https://cdn.example/track-10.flac"), fake.loadedUrls)
        assertEquals("FLAC", store.state.value.player.formatLabel)
        assertTrue(store.state.value.player.isPlaying)

        // Pause and resume
        store.togglePlayPause()
        runCurrent()
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(1, fake.pauseCalls)

        store.togglePlayPause()
        runCurrent()
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(1, fake.playCalls)

        // Seek by fraction and delta
        store.seekTo(0.5f)
        runCurrent()
        assertEquals(50f, store.state.value.player.positionSec)
        assertEquals(50f, fake.seeks.last())

        store.seekBy(-5f)
        runCurrent()
        assertEquals(45f, store.state.value.player.positionSec)
        assertEquals(45f, fake.seeks.last())

        // Volume and mute
        store.setVolume(0.35f)
        assertEquals(0.35f, fake.lastVolume)
        assertFalse(fake.lastMuted)

        store.toggleMute()
        assertTrue(fake.lastMuted)

        store.setVolume(0f)
        assertTrue(fake.lastMuted)
        store.toggleMute()
        assertFalse(fake.lastMuted)
        assertEquals(0.5f, fake.lastVolume)

        store.release()
        api.close()
    }

    @Test
    fun repeatModesAndAutoEndWorkWithAudioPlayer() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        val tracks = listOf(sampleTrack("1"), sampleTrack("2"))

        store.playQueue(tracks, 0)
        runCurrent()
        waitForCondition { fake.loadedUrls.size >= 1 }
        runCurrent()
        assertEquals(0, store.state.value.player.index)

        // RepeatMode.Off: end of track 0 advances to track 1
        fake.emitEnded()
        runCurrent()
        waitForCondition { fake.loadedUrls.size >= 2 }
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertEquals("https://cdn.example/track-2.flac", fake.loadedUrls.last())

        // RepeatMode.Off: end of last track stops playback
        fake.emitEnded()
        runCurrent()
        assertEquals(1, store.state.value.player.index)
        assertFalse(store.state.value.player.isPlaying)

        // RepeatMode.All: pressing play restarts, then ending wraps to 0
        store.cycleRepeat() // Off -> All
        assertEquals(RepeatMode.All, store.state.value.player.repeatMode)
        store.togglePlayPause()
        runCurrent()
        assertTrue(store.state.value.player.isPlaying)

        fake.emitEnded()
        runCurrent()
        waitForCondition { fake.loadedUrls.size >= 3 }
        runCurrent()
        assertEquals(0, store.state.value.player.index)
        assertTrue(store.state.value.player.isPlaying)

        // RepeatMode.One: ending replays track 0 from 0 without switching index
        store.cycleRepeat() // All -> One
        assertEquals(RepeatMode.One, store.state.value.player.repeatMode)
        val seeksBefore = fake.seeks.size
        fake.emitEnded()
        runCurrent()
        assertEquals(0, store.state.value.player.index)
        assertTrue(store.state.value.player.isPlaying)
        assertTrue(fake.seeks.size > seeksBefore)
        assertEquals(0f, fake.seeks.last())

        store.release()
        api.close()
    }

    @Test
    fun shuffleVisitsEveryTrackAndSupportsPrevNavigation() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        val tracks = (1..4).map { sampleTrack("$it") }

        store.playQueue(tracks, 0)
        runCurrent()
        store.toggleShuffle()
        assertTrue(store.state.value.player.shuffle)

        val visited = mutableListOf(store.state.value.player.index)
        repeat(3) {
            store.nextTrack()
            runCurrent()
            visited += store.state.value.player.index
        }
        assertEquals(setOf(0, 1, 2, 3), visited.toSet())

        // Prev at position <= 3s goes back along the exact shuffle order
        val expectedPrev = visited[2]
        store.prevTrack()
        testScheduler.advanceTimeBy(150L)
        runCurrent()
        assertEquals(expectedPrev, store.state.value.player.index)

        // Prev at position > 3s restarts current track instead of switching
        fake.emitPosition(12f)
        runCurrent()
        store.prevTrack()
        runCurrent()
        assertEquals(expectedPrev, store.state.value.player.index)
        assertEquals(0f, store.state.value.player.positionSec)

        store.release()
        api.close()
    }

    @Test
    fun volumeCurveAndR128NormalizationMathAreAccurate() {
        assertEquals(0.0f, volumeToGain(0f), 0.0001f)
        assertEquals(0.36f, volumeToGain(0.6f), 0.0001f)
        assertEquals(0.64f, volumeToGain(0.8f), 0.0001f)
        assertEquals(1.0f, volumeToGain(1.0f), 0.0001f)
        assertEquals(0.0f, volumeToGain(-0.5f), 0.0001f)
        assertEquals(1.0f, volumeToGain(1.5f), 0.0001f)
        assertEquals(0.0f, volumeToGain(Float.NaN), 0.0001f)

        // Loud track (-6 LUFS) -> -8 dB attenuation
        assertEquals(-8.0f, computeTrackNormalizationGainDb(-6.0f), 0.001f)
        // Quiet track (-20 LUFS) -> +6 dB boost
        assertEquals(6.0f, computeTrackNormalizationGainDb(-20.0f), 0.001f)
        // Very quiet track (-30 LUFS) -> clamped to +6 dB
        assertEquals(6.0f, computeTrackNormalizationGainDb(-30.0f), 0.001f)
        // Very loud track (0 LUFS) -> clamped to -12 dB
        assertEquals(-12.0f, computeTrackNormalizationGainDb(0.0f), 0.001f)
        // Quiet track with high true peak (-2 dBTP) -> capped at -1 - (-2) = +1 dB
        assertEquals(1.0f, computeTrackNormalizationGainDb(-20.0f, -2.0f), 0.001f)
        // Track at target (-14 LUFS) with +1.5 dBTP -> -2.5 dB true-peak protection
        assertEquals(-2.5f, computeTrackNormalizationGainDb(-14.0f, 1.5f), 0.001f)
        // Missing / non-finite metadata -> 0 dB
        assertEquals(0.0f, computeTrackNormalizationGainDb(null, null), 0.001f)
        assertEquals(0.0f, computeTrackNormalizationGainDb(Float.NaN, -1.0f), 0.001f)
        assertEquals(0.0f, computeTrackNormalizationGainDb(Float.POSITIVE_INFINITY, -1.0f), 0.001f)
        // Non-finite true peak falls back to raw gain
        assertEquals(6.0f, computeTrackNormalizationGainDb(-20.0f, Float.NaN), 0.001f)

        assertEquals(1.0f, dbToLinearGain(0f), 0.0001f)
        assertEquals(1.99526f, dbToLinearGain(6f), 0.001f)
        assertEquals(0.50119f, dbToLinearGain(-6f), 0.001f)
        assertEquals(0.25119f, dbToLinearGain(-12f), 0.001f)
        assertEquals(1.0f, dbToLinearGain(Float.NaN), 0.0001f)

        // JSON parser & OfflineTrackMeta preserve both r128I and r128Tp
        val parsed = JsonParsers.parseTrack(
            Json.parseToJsonElement(
                """{"id":"99","title":"Norm","r128":{"i":-18.5,"tp":-1.25}}""",
            ),
        )
        assertEquals(-18.5f, parsed?.r128I)
        assertEquals(-1.25f, parsed?.r128Tp)
        val restored = OfflineTrackMeta.fromTrack(
            track = parsed!!,
            fileName = "99.mp3",
            formatLabel = "MP3",
            sizeBytes = 1024L,
            savedAtMs = 1L,
        ).toTrack()
        assertEquals(-18.5f, restored.r128I)
        assertEquals(-1.25f, restored.r128Tp)

        // OfflinePendingTrack also preserves r128I and r128Tp
        val pendingRestored = OfflinePendingTrack.fromTrack(parsed).toTrack()
        assertEquals(-18.5f, pendingRestored.r128I)
        assertEquals(-1.25f, pendingRestored.r128Tp)

        // resolveEffectiveNormalizationGainDb fallback chain:
        // 1. Exact R128 metadata wins over analyzed/RMS
        assertEquals(
            -4.0f,
            resolveEffectiveNormalizationGainDb(r128I = -10.0f, r128Tp = -1.0f, analyzedLoudnessDb = -8.0f, meanRms = 0.5f),
            0.001f,
        )
        // 2. Analyzed loudness fallback when R128 missing
        assertEquals(
            -6.0f,
            resolveEffectiveNormalizationGainDb(r128I = null, r128Tp = null, analyzedLoudnessDb = -8.0f, meanRms = 0.5f),
            0.001f,
        )
        // 3. meanRms fallback when R128 & analyzed loudness missing
        val expectedFromRms = computeTrackNormalizationGainDb(
            (20.0 * kotlin.math.log10(0.25) - 0.691).toFloat(),
        )
        assertEquals(
            expectedFromRms,
            resolveEffectiveNormalizationGainDb(r128I = null, r128Tp = null, analyzedLoudnessDb = null, meanRms = 0.25f),
            0.001f,
        )
        // 4. Conservative -4.0 dB fallback when all metadata missing
        assertEquals(
            DEFAULT_MISSING_R128_FALLBACK_DB,
            resolveEffectiveNormalizationGainDb(r128I = null, r128Tp = null, analyzedLoudnessDb = null, meanRms = null),
            0.001f,
        )
    }

    @Test
    fun legacySettingsWithRemovedLogVolumeKeyDeserializeCleanly() {
        val decoded = PersistedSettings.decodeOrDefault("""{"volume":0.55,"logVolume":true,"normalizeVolume":true}""")
        assertEquals(0.55f, decoded.volume, 0.0001f)
        assertTrue(decoded.normalizeVolume)
    }

    @Test
    fun settingsPersistAndRestoreAcrossAppStoreRestarts() = runTest {
        var savedJson: String? = null
        val memStorage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = PersistedSettings.decodeOrDefault(savedJson)
            override fun save(settings: PersistedSettings) {
                savedJson = PersistedSettings.encode(settings)
            }
        }

        val api1 = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake1 = FakeAudioPlayer()
        val store1 = AppStore(api = api1, scope = backgroundScope, audioPlayer = fake1, settingsStorage = memStorage)

        store1.setVolume(0.42f)
        store1.setNormalizeVolume(true)
        store1.setEqEnabled(true)
        store1.selectEqPreset(14) // Rock
        store1.setEqPreamp(1.2f)
        store1.setQuality(1)
        store1.toggleShuffle()
        store1.cycleRepeat() // Off -> All
        store1.setDarkTheme(false)
        store1.setCustomAccent(true)
        store1.setLang("en")
        store1.toggleSidebar()
        store1.release()
        api1.close()

        // New AppStore instance simulates app restart
        val api2 = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake2 = FakeAudioPlayer()
        val store2 = AppStore(api = api2, scope = backgroundScope, audioPlayer = fake2, settingsStorage = memStorage)
        val restored = store2.state.value

        assertEquals(0.42f, restored.player.volume, 0.0001f)
        assertEquals(0.42f, fake2.lastVolume, 0.0001f)
        assertTrue(restored.normalizeVolume)
        assertTrue(fake2.lastNormalizeVolume)
        assertTrue(restored.eq.enabled)
        assertEquals(14, restored.eq.presetIndex)
        assertEquals(1.2f, restored.eq.preamp, 0.0001f)
        assertEquals(AudioEq.PRESETS[14].gains, restored.eq.gains)
        assertEquals(restored.eq, fake2.lastEq)
        assertEquals(1, restored.audioQuality)
        assertEquals(1, api2.quality)
        assertTrue(restored.player.shuffle)
        assertEquals(RepeatMode.All, restored.player.repeatMode)
        assertFalse(restored.darkTheme)
        assertTrue(restored.customAccent)
        assertEquals("en", restored.lang)
        assertTrue(restored.sidebarCollapsed)

        store2.release()
        api2.close()
    }

    @Test
    fun fakeFlacFallsBackAutomaticallyToMp3320() = runTest {
        val engine = MockEngine { req ->
            val path = req.url.encodedPath
            when {
                path.endsWith("/get-file-info") && req.url.parameters["quality"] == "lossless" -> respond(
                    content = """{"result":{"downloadInfo":{"trackId":"77","codec":"flac-mp4","url":"https://cdn.example/fake-77.mp4"}}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.endsWith("/get-file-info") -> respond(
                    content = """{"result":{}}""",
                    status = HttpStatusCode.NotFound,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.endsWith("/tracks/77/download-info") -> respond(
                    content = """{"result":[{"codec":"mp3","bitrateInKbps":320,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/info/77"}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                req.url.toString() == "https://storage.mds.yandex.net/info/77" -> respond(
                    content = "<download-info><host>s1.yandex.net</host><path>/a/77.mp3</path><ts>999</ts><s>sig</s></download-info>",
                    status = HttpStatusCode.OK,
                )
                else -> respond(
                    content = """{"result":{}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val fake = FakeAudioPlayer().apply { simulateFakeFlacCodec = "aac" }
        val plusAccount = AccountStatusResult(account = AccountInfo(uid = 1L), plus = PlusInfo(hasPlus = true))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = plusAccount, audioPlayer = fake)
        store.setQuality(0)

        store.playQueue(listOf(sampleTrack("77")), 0)
        runCurrent()
        waitForCondition { fake.loadedUrls.size >= 2 }
        runCurrent()

        assertEquals("https://cdn.example/fake-77.mp4", fake.loadedUrls[0])
        assertTrue(fake.loadedUrls[1].contains("/a/77.mp3"), "Expected MP3 fallback URL, got ${fake.loadedUrls[1]}")
        assertEquals("MP3 320", store.state.value.player.formatLabel)
        assertTrue(store.state.value.player.isPlaying)

        store.release()
        api.close()
    }

    @Test
    fun playOrToggleQueueTrackTogglesCurrentTrackAndSwitchesOnDifferentTrack() = runTest {
        val api = YaMusicApi(HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }))
        val store = AppStore(api = api, scope = backgroundScope)
        val t1 = sampleTrack("t1")
        val t2 = sampleTrack("t2")
        val tracks = listOf(t1, t2)

        // Empty list is a no-op
        store.playOrToggleQueueTrack(emptyList(), 0, "Empty")
        assertEquals(null, store.state.value.player.currentTrack)

        // Clicking a track when nothing is playing starts playback
        store.playOrToggleQueueTrack(tracks, 0, "Мой плейлист")
        assertEquals("t1", store.state.value.player.currentTrack?.id)
        assertTrue(store.state.value.player.isPlaying)

        // Seek forward and click the same playing track -> pauses and preserves position
        store.seekTo(0.25f)
        val posBeforePause = store.state.value.player.positionSec
        assertTrue(posBeforePause > 0f)
        store.playOrToggleQueueTrack(tracks, 0, "Мой плейлист")
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(posBeforePause, store.state.value.player.positionSec)

        // Clicking the same paused track again -> resumes from preserved position
        store.playOrToggleQueueTrack(listOf(t1), 0, "Другой список")
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(posBeforePause, store.state.value.player.positionSec)

        // Clicking a different track -> switches to it from 0f
        store.playOrToggleQueueTrack(tracks, 1, "Мой плейлист")
        assertEquals("t2", store.state.value.player.currentTrack?.id)
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(0f, store.state.value.player.positionSec)

        // Out-of-bounds index is coerced safely to last track (t2, currently playing) -> pauses
        store.playOrToggleQueueTrack(tracks, 99, "Мой плейлист")
        assertEquals("t2", store.state.value.player.currentTrack?.id)
        assertFalse(store.state.value.player.isPlaying)

        // selectQueueIndex on current index toggles play/pause while preserving position
        store.selectQueueIndex(1)
        assertTrue(store.state.value.player.isPlaying)
        store.seekTo(0.5f)
        val posOnT2 = store.state.value.player.positionSec
        store.selectQueueIndex(1)
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(posOnT2, store.state.value.player.positionSec)

        // selectQueueIndex on another index switches track
        store.selectQueueIndex(0)
        assertEquals("t1", store.state.value.player.currentTrack?.id)
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(0f, store.state.value.player.positionSec)

        store.release()
        api.close()
    }

    @Test
    fun playOrToggleQueueTrackWithAudioPlayerPausesResumesAndRestartsAfterEnded() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        val t1 = sampleTrack("101")
        val t2 = sampleTrack("102")
        val tracks = listOf(t1, t2)

        // Initial click starts playback and loads stream once
        store.playOrToggleQueueTrack(tracks, 0, "Плейлист")
        runCurrent()
        waitForCondition { fake.loadedUrls.size == 1 }
        runCurrent()
        assertEquals("101", store.state.value.player.currentTrack?.id)
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(1, fake.loadedUrls.size)

        // Advance position and click the same playing track -> pauses without reloading stream
        fake.emitPosition(37f)
        runCurrent()
        waitForCondition { store.playbackPositionSec.value == 37f }
        store.playOrToggleQueueTrack(tracks, 0, "Плейлист")
        assertFalse(store.state.value.player.isPlaying)
        assertEquals(1, fake.pauseCalls)
        assertEquals(1, fake.loadedUrls.size)
        assertEquals(37f, store.state.value.player.positionSec)

        // Click the same paused track again -> resumes without reloading stream
        store.playOrToggleQueueTrack(listOf(t1), 0, "Другой список")
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(1, fake.playCalls)
        assertEquals(1, fake.loadedUrls.size)
        assertEquals(37f, store.state.value.player.positionSec)

        // When a single-track queue reaches PlaybackStatus.Ended, clicking it restarts from 0f
        store.playQueue(listOf(t2), 0, "Трек")
        testScheduler.advanceTimeBy(150L)
        runCurrent()
        waitForCondition { fake.loadedUrls.size == 2 }
        runCurrent()
        fake.emitEnded()
        runCurrent()
        waitForCondition { !store.state.value.player.isPlaying }
        store.playOrToggleQueueTrack(listOf(t2), 0, "Трек")
        assertTrue(store.state.value.player.isPlaying)
        assertEquals(0f, store.state.value.player.positionSec)
        assertEquals(0f, fake.seeks.last())
        assertEquals(2, fake.playCalls)
        assertEquals(2, fake.loadedUrls.size)

        store.release()
        api.close()
    }

    @Test
    fun externalAudioInterruptionPauseAndResumeSyncsStoreIsPlaying() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)

        val t1 = sampleTrack("301")
        store.playQueue(listOf(t1), 0, "Трек")
        runCurrent()
        waitForCondition { fake.loadedUrls.size == 1 }
        runCurrent()
        assertTrue(store.state.value.player.isPlaying)

        // Simulate OS-initiated pause (e.g. iOS headphone disconnect or incoming call)
        fake.pause()
        runCurrent()
        waitForCondition { !store.state.value.player.isPlaying }
        assertFalse(store.state.value.player.isPlaying)

        // Simulate OS-initiated resume after interruption ends with ShouldResume
        fake.play()
        runCurrent()
        waitForCondition { store.state.value.player.isPlaying }
        assertTrue(store.state.value.player.isPlaying)

        store.release()
        api.close()
    }

    @Test
    fun mediaBridgeOnSeekToSeeksInSecondsNotFraction() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)

        val t1 = sampleTrack("401", durationMs = 200_000L)
        store.playQueue(listOf(t1), 0, "Трек")
        runCurrent()
        waitForCondition { fake.loadedUrls.size == 1 }
        runCurrent()

        var forceSyncCount = 0
        val handler = createMediaPlaybackControlHandler(store, onSeekSync = { forceSyncCount++ })
        handler.onSeekTo(45_000L)
        runCurrent()

        assertEquals(1, forceSyncCount)
        assertEquals(45f, store.state.value.player.positionSec, 0.01f)
        assertEquals(45f, store.mediaTimeline.value.positionSec, 0.01f)
        assertEquals(45f, fake.seeks.last(), 0.01f)

        store.release()
        api.close()
    }

    @Test
    fun asyncPlayerWithSyncInstanceIdPublishesPositionAcrossTrackSwitchesAndCrossfades() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        var nextInstanceId = 0L
        var activeInstanceId = 0L
        val asyncPlayer = object : AudioPlayer {
            private val backingState = MutableStateFlow(AudioPlaybackState())
            override val state: StateFlow<AudioPlaybackState> = backingState
            val loadedUrls = mutableListOf<String>()

            override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
                load(url, userAgent, autoPlay, expectFlac, 0f, 0f)
            }

            override fun load(
                url: String,
                userAgent: String,
                autoPlay: Boolean,
                expectFlac: Boolean,
                normalizationGainDb: Float,
                startPositionSec: Float,
            ) {
                loadedUrls += url
                val gen = ++nextInstanceId
                activeInstanceId = gen
                backingState.value = AudioPlaybackState(
                    status = PlaybackStatus.Loading,
                    positionSec = startPositionSec,
                    buffering = autoPlay,
                    playbackInstanceId = gen,
                    playbackRate = 1f,
                )
            }

            override fun crossfadeTo(
                url: String,
                userAgent: String,
                expectFlac: Boolean,
                durationSec: Float,
                djMode: Boolean,
                djSettings: com.yawave.app.audio.DjMixSettings,
                seekToSec: Float,
                outgoingBpm: Float?,
                incomingBpm: Float?,
                incomingGainTrim: Float?,
                normalizationGainDb: Float,
            ) {
                loadedUrls += url
                val gen = ++nextInstanceId
                activeInstanceId = gen
                backingState.value = AudioPlaybackState(
                    status = PlaybackStatus.Loading,
                    positionSec = seekToSec,
                    buffering = true,
                    playbackInstanceId = gen,
                    playbackRate = 1f,
                )
            }

            override fun play() {}
            override fun pause() {}
            override fun stop() {}
            override fun seekTo(positionSec: Float) {}
            override fun setVolume(volume: Float) {}
            override fun setMuted(muted: Boolean) {}
            override fun release() {}

            fun emitAsyncTick(posSec: Float, rate: Float = 1f) {
                backingState.value = AudioPlaybackState(
                    status = PlaybackStatus.Playing,
                    positionSec = posSec,
                    durationSec = 180f,
                    buffering = false,
                    playbackInstanceId = activeInstanceId,
                    playbackRate = rate,
                )
            }
        }
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = asyncPlayer)
        val queue = listOf(sampleTrack("501"), sampleTrack("502"), sampleTrack("503"))

        // Track 1 via load()
        store.playQueue(queue, 0, "Тест")
        runCurrent()
        waitForCondition { asyncPlayer.loadedUrls.size == 1 }
        asyncPlayer.emitAsyncTick(12.5f)
        runCurrent()
        assertEquals(12.5f, store.playbackPositionSec.value, 0.01f)
        assertEquals(12.5f, store.mediaTimeline.value.positionSec, 0.01f)
        assertFalse(store.mediaTimeline.value.isBuffering)

        // Track 2 via load() -> must NOT drop ticks due to stale expectedAudioInstance
        store.nextTrack()
        runCurrent()
        waitForCondition { asyncPlayer.loadedUrls.size == 2 }
        asyncPlayer.emitAsyncTick(27.25f)
        runCurrent()
        assertEquals(27.25f, store.playbackPositionSec.value, 0.01f)
        assertEquals(27.25f, store.mediaTimeline.value.positionSec, 0.01f)
        assertFalse(store.mediaTimeline.value.isBuffering)

        // Track 3 via manual DJ crossfadeTo() -> must sync position & playbackRate immediately
        store.setDjMix(true)
        store.updateDjSettings {
            it.copy(
                engineVersion = com.yawave.app.audio.DjEngineVersion.V2,
                mixOnManualSkip = true,
            )
        }
        store.nextTrack()
        runCurrent()
        waitForCondition { asyncPlayer.loadedUrls.size == 3 }
        asyncPlayer.emitAsyncTick(8.75f, rate = 1.04f)
        runCurrent()
        assertEquals(8.75f, store.playbackPositionSec.value, 0.01f)
        assertEquals(8.75f, store.mediaTimeline.value.positionSec, 0.01f)
        assertEquals(1.04f, store.mediaTimeline.value.playbackRate, 0.001f)
        assertFalse(store.mediaTimeline.value.isBuffering)

        store.release()
        api.close()
    }

    @Test
    fun nonCrossfadeSwitchWithoutPreloadPausesOldAudioImmediately() = runTest {
        val track2Gate = CompletableDeferred<Unit>()
        val track2Requested = CompletableDeferred<Unit>()
        var streamRequests = 0
        val api = mockStreamApi(StandardTestDispatcher(testScheduler)) {
            streamRequests++
            if (streamRequests == 2) {
                track2Requested.complete(Unit)
                track2Gate.await()
            }
        }
        val fake = FakeAudioPlayer()
        val store = AppStore(api = api, scope = backgroundScope, audioPlayer = fake)
        try {
            val queue = listOf(sampleTrack("601"), sampleTrack("602"))
            store.playQueue(queue, 0)
            runCurrent()
            assertEquals(PlaybackStatus.Playing, fake.state.value.status)
            val pausesBefore = fake.pauseCalls
            val stopsBefore = fake.stopCalls

            store.nextTrack()
            // Old track is silenced immediately via non-blocking pause(), not blocking stop().
            assertEquals(pausesBefore + 1, fake.pauseCalls)
            assertEquals(stopsBefore, fake.stopCalls)
            assertEquals(PlaybackStatus.Paused, fake.state.value.status)

            testScheduler.advanceTimeBy(150L)
            runCurrent()
            assertTrue(track2Requested.isCompleted)
            track2Gate.complete(Unit)
            runCurrent()
            assertEquals(2, fake.loadedUrls.size)
            assertEquals("https://cdn.example/track-602.flac", fake.loadedUrls.last())
        } finally {
            track2Gate.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun plausibleOfflineAudioSizeRejectsTruncatedLongTracks() = runTest {
        val api = mockStreamApi(StandardTestDispatcher(testScheduler))
        val store = AppStore(api = api, scope = backgroundScope)
        try {
            assertFalse(store.isPlausibleOfflineAudioSize(sizeBytes = 0L, durationMs = 30_000L))
            // < 15s clips accept any positive byte size
            assertTrue(store.isPlausibleOfflineAudioSize(sizeBytes = 10_000L, durationMs = 10_000L))
            // 15-59s tracks require >= 32_768 bytes (unified with OfflineMusicStore.isPlausibleAudioFileSize)
            assertFalse(store.isPlausibleOfflineAudioSize(sizeBytes = 10_000L, durationMs = 30_000L))
            assertTrue(store.isPlausibleOfflineAudioSize(sizeBytes = 32_768L, durationMs = 30_000L))
            // 3-minute track requires >= 180 * 3_000 = 540_000 bytes (~24 kbps minimum)
            assertFalse(store.isPlausibleOfflineAudioSize(sizeBytes = 360_000L, durationMs = 180_000L))
            assertTrue(store.isPlausibleOfflineAudioSize(sizeBytes = 540_000L, durationMs = 180_000L))
        } finally {
            store.release()
            api.close()
        }
    }
}
