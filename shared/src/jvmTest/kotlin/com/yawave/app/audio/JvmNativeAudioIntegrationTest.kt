package com.yawave.app.audio

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class JvmNativeAudioIntegrationTest {

    private data class AudioFixtures(
        val dir: File,
        val wav: File,
        val mp3: File,
        val flac: File,
        val m4a: File,
    ) {
        fun cleanup() {
            dir.deleteRecursively()
        }
    }

    private fun generateFixtures(durationSec: Int = 8): AudioFixtures {
        val ffmpeg = DesktopMediaTools().ffmpeg()
        assertNotNull(ffmpeg, "ffmpeg must be installed to generate real audio fixtures")
        val dir = Files.createTempDirectory("yawave-native-audio-e2e-").toFile()
        val wav = File(dir, "tone.wav")
        val mp3 = File(dir, "tone.mp3")
        val flac = File(dir, "tone.flac")
        val m4a = File(dir, "tone.m4a")

        // Generate a stereo 48kHz WAV with pulsed 220Hz/440Hz content so analyzer & playback have rich signal.
        runFfmpeg(
            ffmpeg,
            "-y", "-v", "error",
            "-f", "lavfi",
            "-i", "aevalsrc=0.45*sin(2*PI*220*t)*(0.5+0.5*sin(2*PI*2*t))+0.25*sin(2*PI*440*t)|0.45*sin(2*PI*220*t)*(0.5+0.5*sin(2*PI*2*t))+0.25*sin(2*PI*330*t):s=48000:d=$durationSec",
            "-c:a", "pcm_s16le",
            wav.absolutePath,
        )
        runFfmpeg(ffmpeg, "-y", "-v", "error", "-i", wav.absolutePath, "-c:a", "libmp3lame", "-b:a", "192k", mp3.absolutePath)
        runFfmpeg(ffmpeg, "-y", "-v", "error", "-i", wav.absolutePath, "-c:a", "flac", flac.absolutePath)
        runFfmpeg(ffmpeg, "-y", "-v", "error", "-i", wav.absolutePath, "-c:a", "aac", "-b:a", "128k", m4a.absolutePath)

        assertTrue(wav.isFile && wav.length() > 1000, "WAV fixture missing")
        assertTrue(mp3.isFile && mp3.length() > 1000, "MP3 fixture missing")
        assertTrue(flac.isFile && flac.length() > 1000, "FLAC fixture missing")
        assertTrue(m4a.isFile && m4a.length() > 1000, "M4A fixture missing")

        return AudioFixtures(dir = dir, wav = wav, mp3 = mp3, flac = flac, m4a = m4a)
    }

    private fun runFfmpeg(ffmpeg: String, vararg args: String) {
        val proc = ProcessBuilder(listOf(ffmpeg) + args)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        assertEquals(0, code, "ffmpeg failed (exit $code): $output")
    }

    private suspend fun awaitState(
        player: AudioPlayer,
        timeoutMs: Long = 10_000L,
        description: String,
        predicate: (AudioPlaybackState) -> Boolean,
    ): AudioPlaybackState {
        return withTimeout(timeoutMs) {
            while (true) {
                val st = player.state.value
                if (predicate(st)) return@withTimeout st
                delay(25)
            }
            @Suppress("UNREACHABLE_CODE")
            player.state.value
        }
    }

    @Test
    fun nativeLibraryLoadsAndCreateAudioPlayerReturnsNativeAudioPlayer() {
        assertTrue(
            JvmNativeAudioJni.isAvailable(),
            "Expected native-audio-desktop library to load cleanly",
        )
        val path = JvmNativeAudioJni.loadedLibraryPath()
        assertNotNull(path, "Expected loadedLibraryPath() to be non-null")

        val player = createAudioPlayer()
        try {
            assertIs<NativeAudioPlayer>(
                player,
                "Expected createAudioPlayer() to return NativeAudioPlayer when libyawave_audio is available",
            )
            assertTrue(player.supportsPlaybackRateControl)
            assertTrue(player.supportsSyncDualDeck)
        } finally {
            player.release()
        }
    }

    @Test
    fun playsLocalFlacMp3AndM4aWithControlsEqNormalizationSeekAndStop() = runBlocking {
        val fixtures = generateFixtures(durationSec = 8)
        val player = createAudioPlayer()
        try {
            assertIs<NativeAudioPlayer>(player)
            player.setMuted(true)
            player.setVolume(0.5f)

            // 1. FLAC local file
            player.load(
                url = fixtures.flac.absolutePath,
                userAgent = "",
                autoPlay = true,
                expectFlac = true,
            )
            val flacPlaying = awaitState(player, description = "FLAC Playing") {
                it.status == PlaybackStatus.Playing && it.durationSec > 5f && it.audioCodec.isNotEmpty()
            }
            assertEquals("flac", flacPlaying.audioCodec.lowercase())
            assertTrue(flacPlaying.durationSec in 7.0f..9.0f, "FLAC duration=${flacPlaying.durationSec}")

            // EQ & normalization controls
            player.setEqualizer(
                AudioEqSettings(
                    enabled = true,
                    preamp = -1.5f,
                    gains = listOf(3f, 2f, 1f, 0f, -1f, 0f, 1f, 2f, 2.5f, 1.5f),
                ),
            )
            player.setNormalizeVolume(true)
            player.setTrackNormalizationGainDb(-3.5f)

            // Seek to 3.0s
            player.seekTo(3.0f)
            val afterSeek = awaitState(player, description = "FLAC seek to ~3s") {
                it.status == PlaybackStatus.Playing && it.positionSec >= 2.2f
            }
            assertTrue(afterSeek.positionSec >= 2.2f, "Expected position >= 2.2s, got ${afterSeek.positionSec}")

            // Pause and resume
            player.pause()
            val paused = awaitState(player, description = "FLAC Paused") {
                it.status == PlaybackStatus.Paused
            }
            assertEquals(PlaybackStatus.Paused, paused.status)

            player.play()
            val resumed = awaitState(player, description = "FLAC Resumed") {
                it.status == PlaybackStatus.Playing
            }
            assertEquals(PlaybackStatus.Playing, resumed.status)

            // 2. MP3 local file
            val prevInstanceId = resumed.playbackInstanceId
            player.load(
                url = fixtures.mp3.absolutePath,
                userAgent = "",
                autoPlay = true,
                expectFlac = false,
            )
            val mp3Playing = awaitState(player, description = "MP3 Playing") {
                it.playbackInstanceId > prevInstanceId &&
                    it.status == PlaybackStatus.Playing &&
                    it.durationSec > 5f &&
                    it.audioCodec.isNotEmpty()
            }
            assertEquals("mp3", mp3Playing.audioCodec.lowercase())
            assertTrue(mp3Playing.durationSec in 7.0f..9.0f, "MP3 duration=${mp3Playing.durationSec}")

            // 3. M4A (AAC) local file
            val mp3InstanceId = mp3Playing.playbackInstanceId
            player.load(
                url = fixtures.m4a.absolutePath,
                userAgent = "",
                autoPlay = true,
                expectFlac = false,
            )
            val m4aPlaying = awaitState(player, description = "M4A Playing") {
                it.playbackInstanceId > mp3InstanceId &&
                    it.status == PlaybackStatus.Playing &&
                    it.durationSec > 5f &&
                    it.audioCodec.isNotEmpty()
            }
            assertTrue(
                m4aPlaying.audioCodec.lowercase().contains("aac"),
                "Expected AAC codec for M4A, got '${m4aPlaying.audioCodec}'",
            )

            // Stop -> Idle
            player.stop()
            val stopped = awaitState(player, description = "Stopped Idle") {
                it.status == PlaybackStatus.Idle
            }
            assertEquals(PlaybackStatus.Idle, stopped.status)
        } finally {
            player.release()
            fixtures.cleanup()
        }
    }

    @Test
    fun streamsOverRealHttp206RangeServerThroughJvmOkHttpRangeStream() = runBlocking {
        val fixtures = generateFixtures(durationSec = 8)
        val payload = fixtures.flac.readBytes()
        val rangeRequestsCount = AtomicInteger(0)
        val observedUserAgent = AtomicReference<String?>(null)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newFixedThreadPool(4)
        server.executor = executor
        server.createContext("/track.flac") { exchange ->
            try {
                val ua = exchange.requestHeaders.getFirst("User-Agent")
                if (!ua.isNullOrBlank()) {
                    observedUserAgent.compareAndSet(null, ua)
                }
                val rangeHeader = exchange.requestHeaders.getFirst("Range")
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Content-Type", "audio/flac")

                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    rangeRequestsCount.incrementAndGet()
                    val spec = rangeHeader.removePrefix("bytes=").trim()
                    val parts = spec.split("-", limit = 2)
                    val start = parts[0].toLong().coerceIn(0L, payload.size.toLong() - 1L)
                    val requestedEnd = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toLong()
                        ?: (payload.size.toLong() - 1L)
                    val end = requestedEnd.coerceIn(start, payload.size.toLong() - 1L)
                    val len = (end - start + 1L).toInt()

                    exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                    exchange.sendResponseHeaders(206, len.toLong())
                    exchange.responseBody.use { out ->
                        out.write(payload, start.toInt(), len)
                    }
                } else {
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { out ->
                        out.write(payload)
                    }
                }
            } finally {
                exchange.close()
            }
        }
        server.start()

        val player = createAudioPlayer()
        try {
            assertIs<NativeAudioPlayer>(player)
            player.setMuted(true)
            val url = "http://127.0.0.1:${server.address.port}/track.flac"
            val expectedUa = "YaWave-E2E-Test/1.0"

            player.load(
                url = url,
                userAgent = expectedUa,
                autoPlay = true,
                expectFlac = true,
            )

            val playing = awaitState(player, description = "HTTP FLAC Playing") {
                it.status == PlaybackStatus.Playing && it.durationSec > 5f && it.audioCodec.isNotEmpty()
            }
            assertEquals("flac", playing.audioCodec.lowercase())
            assertTrue(playing.durationSec in 7.0f..9.0f, "HTTP FLAC duration=${playing.durationSec}")
            assertTrue(rangeRequestsCount.get() > 0, "Expected at least one HTTP 206 Range request")
            assertEquals(expectedUa, observedUserAgent.get(), "Expected User-Agent header to propagate")

            // Seek over HTTP Range
            player.seekTo(4.0f)
            val afterSeek = awaitState(player, description = "HTTP FLAC seek to ~4s") {
                it.status == PlaybackStatus.Playing && it.positionSec >= 3.2f
            }
            assertTrue(afterSeek.positionSec >= 3.2f, "Expected HTTP seek position >= 3.2s, got ${afterSeek.positionSec}")
        } finally {
            player.release()
            server.stop(0)
            executor.shutdownNow()
            fixtures.cleanup()
        }
    }

    @Test
    fun supportsPreloadNextStandardAndDjMixV2CrossfadeAndDeferredPreload() = runBlocking {
        val fixtures = generateFixtures(durationSec = 10)
        val player = createAudioPlayer()
        try {
            assertIs<NativeAudioPlayer>(player)
            player.setMuted(true)

            // Load Track A (FLAC)
            player.load(
                url = fixtures.flac.absolutePath,
                userAgent = "",
                autoPlay = true,
                expectFlac = true,
            )
            val trackA = awaitState(player, description = "Track A Playing") {
                it.status == PlaybackStatus.Playing && it.audioCodec.equals("flac", ignoreCase = true)
            }
            val genA = trackA.playbackInstanceId

            // Preload Track B (MP3)
            player.preloadNext(
                url = fixtures.mp3.absolutePath,
                userAgent = "",
                expectFlac = false,
                normalizationGainDb = -2.0f,
            )
            delay(250)

            // Standard equal-power crossfade to Track B (MP3)
            player.crossfadeTo(
                url = fixtures.mp3.absolutePath,
                userAgent = "",
                expectFlac = false,
                durationSec = 0.8f,
                djMode = false,
                normalizationGainDb = -2.0f,
            )

            // Immediately call preloadNext(Track C) while crossfade is uncommitted/active
            // to exercise NativeAudioPlayer's preloadNext deferral path!
            player.preloadNext(
                url = fixtures.m4a.absolutePath,
                userAgent = "",
                expectFlac = false,
                normalizationGainDb = -1.5f,
            )

            val trackB = awaitState(player, description = "Crossfaded to Track B (MP3)") {
                it.playbackInstanceId > genA &&
                    it.status == PlaybackStatus.Playing &&
                    it.audioCodec.equals("mp3", ignoreCase = true)
            }
            val genB = trackB.playbackInstanceId
            assertTrue(genB > genA)

            // Wait for standard crossfade envelope to complete
            delay(1_100)

            // DJ Mix V2 crossfade into Track C (M4A)
            val djSettings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                durationSec = 0.8f,
            )
            player.setDjSettings(djSettings, enabled = true)
            player.crossfadeTo(
                url = fixtures.m4a.absolutePath,
                userAgent = "",
                expectFlac = false,
                durationSec = 0.8f,
                djMode = true,
                djSettings = djSettings,
                seekToSec = 1.0f,
                outgoingBpm = 120f,
                incomingBpm = 122f,
                incomingGainTrim = 0.95f,
                normalizationGainDb = -1.5f,
            )

            val trackC = awaitState(player, description = "DJ Mix V2 crossfaded to Track C (M4A)") {
                it.playbackInstanceId > genB &&
                    it.status == PlaybackStatus.Playing &&
                    it.audioCodec.lowercase().contains("aac")
            }
            assertTrue(trackC.playbackInstanceId > genB)
            assertFalse(trackC.error != null, "Unexpected error after DJ Mix V2 crossfade: ${trackC.error}")
        } finally {
            player.release()
            fixtures.cleanup()
        }
    }

    @Test
    fun analyzesTrackInProcessViaNativeJni() = runBlocking {
        assertTrue(JvmNativeAudioJni.isAvailable(), "Native JNI must be available for in-process analysis test")
        val fixtures = generateFixtures(durationSec = 10)
        try {
            val profile = PlatformTrackAnalyzer.analyzeTrack(
                trackId = "e2e-jni-mp3",
                urlOrPath = fixtures.mp3.absolutePath,
                userAgent = "",
                durationHintSec = 10f,
            )
            assertNotNull(profile, "Expected non-null TrackAudioProfile from in-process JNI analyzer")
            assertEquals("e2e-jni-mp3", profile.trackId)
            assertTrue(profile.isFullAnalysis)
            assertTrue(profile.durationSec in 9.0f..11.0f, "Analyzed duration=${profile.durationSec}")
            assertTrue(profile.integratedDb.isFinite(), "integratedDb must be finite, got ${profile.integratedDb}")
            assertTrue(profile.integratedRms.isFinite() && profile.integratedRms > 0f, "integratedRms=${profile.integratedRms}")
            assertTrue(profile.energyScaleRms.isFinite() && profile.energyScaleRms > 0f, "energyScaleRms=${profile.energyScaleRms}")
            assertEquals(128, profile.energyCurve.size)
            assertTrue(profile.energyCurve.all { it.isFinite() })
        } finally {
            fixtures.cleanup()
        }
    }
}
