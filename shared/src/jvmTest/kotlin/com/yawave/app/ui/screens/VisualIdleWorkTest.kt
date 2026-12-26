package com.yawave.app.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.components.rememberAuraClock
import com.yawave.app.ui.shell.FullscreenPlayer
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.WaveUiState
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.StaticWaveBitmapCache
import com.yawave.app.ui.wave.VibePalette
import com.yawave.app.ui.wave.renderStaticWaveBitmap
import kotlin.math.abs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalComposeUiApi::class)
class VisualIdleWorkTest {
    @Test
    fun auraClockRetainsPhaseAcrossPauseAndResume() {
        var active by mutableStateOf(true)
        var phase = 0f
        val scene = ImageComposeScene(width = 10, height = 10, density = Density(1f)) {
            phase = rememberAuraClock(active)
        }
        try {
            repeat(12) { scene.render(it * 100_000_000L).close() }
            val beforePause = phase
            assertTrue(beforePause > 0.5f, "Aura must have accumulated animation time")
            active = false
            repeat(4) { scene.render((it + 12) * 100_000_000L).close() }
            val pausedPhase = phase
            assertTrue(pausedPhase >= beforePause, "Pausing the aura must not reset its phase")
            repeat(4) { scene.render((it + 16) * 100_000_000L).close() }
            assertEquals(pausedPhase, phase, "Paused clock must retain its phase after the effect settles")
            active = true
            scene.render(2_000_000_000L).close()
            scene.render(2_100_000_000L).close()
            assertTrue(phase >= pausedPhase, "Resuming the aura must not reset its phase to zero")
            assertTrue(phase < pausedPhase + 0.3f, "Paused wall time must not advance the animation")
            scene.render(2_200_000_000L).close()
            assertTrue(phase > pausedPhase, "The clock must advance after resuming")
        } finally {
            scene.close()
        }
    }

    @Test
    fun pausedFullscreenStopsRequestingAnimationFramesAndResumesWithPlayback() {
        var playing by mutableStateOf(true)
        val track = Track(id = "idle-test", title = "Short title", artists = "Artist")
        val scene = ImageComposeScene(width = 320, height = 240, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                FullscreenPlayer(
                    player = PlayerUiState(queue = listOf(track), index = 0, isPlaying = playing, fullscreenOpen = true),
                    narrow = false,
                    likedTrackIds = emptySet(),
                    blurredBg = false,
                    beatPulse = true,
                    coverShake = false,
                    onClose = {}, onTogglePlay = {}, onPrev = {}, onNext = {}, onSeek = {},
                    onToggleLike = {}, onToggleShuffle = {}, onCycleRepeat = {},
                    onSelectSidePanel = {}, onSelectQueueIndex = {}, onPlaySimilar = { _, _ -> },
                    onArtistClick = {},
                )
            }
        }
        try {
            repeat(12) { scene.render(it * 100_000_000L).close() }
            assertTrue(scene.hasInvalidations(), "Playing aura should keep animating")
            playing = false
            repeat(12) { scene.render((it + 12) * 100_000_000L).close() }
            println("Paused fullscreen pending frames: ${scene.hasInvalidations()}")
            assertFalse(scene.hasInvalidations(), "Paused fullscreen must stop scheduling frames after transitions settle")
            playing = true
            repeat(3) { scene.render((it + 24) * 100_000_000L).close() }
            assertTrue(scene.hasInvalidations(), "Playback should restart aura animation")
        } finally {
            scene.close()
        }
    }

    @Test
    fun waveStopsRequestingFramesWhileFullscreenCoversItAndResumesOnReturn() {
        var fullscreen by mutableStateOf(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi(HttpClient(MockEngine { respond("{\"result\":{}}") }))
        val store = AppStore(api = api, scope = scope)
        val scene = ImageComposeScene(width = 320, height = 240, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                WavePage(
                    state = AppUiState(
                        player = PlayerUiState(fullscreenOpen = fullscreen),
                        wave = WaveUiState(wheel = listOf(WheelItem(name = "Wave", seeds = listOf("user:onyourwave")))),
                    ),
                    store = store,
                    narrow = false,
                )
            }
        }
        try {
            repeat(12) { scene.render(it * 100_000_000L).close() }
            assertTrue(scene.hasInvalidations(), "Visible Wave should animate")
            fullscreen = true
            repeat(12) { scene.render((it + 12) * 100_000_000L).close() }
            println("Covered Wave pending frames: ${scene.hasInvalidations()}")
            assertFalse(scene.hasInvalidations(), "Covered Wave must stop scheduling animation frames")
            fullscreen = false
            repeat(3) { scene.render((it + 24) * 100_000_000L).close() }
            assertTrue(scene.hasInvalidations(), "Wave should resume when fullscreen closes")
        } finally {
            scene.close()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun staticWaveBitmapRendersVisibleWaveAndAdaptsToTrackAndWinterPalettes() {
        fun summarize(palette: VibePalette): Triple<Int, Double, DoubleArray> {
            val bmp = renderStaticWaveBitmap(palette)
            assertEquals(256, bmp.width, "Static Wave bitmap width must be 256")
            assertEquals(256, bmp.height, "Static Wave bitmap height must be 256")
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.readPixels(pixels)
            var visible = 0
            var rSum = 0.0
            var gSum = 0.0
            var bSum = 0.0
            for (px in pixels) {
                val a = (px ushr 24) and 0xFF
                if (a >= 16) {
                    visible++
                    rSum += (px ushr 16) and 0xFF
                    gSum += (px ushr 8) and 0xFF
                    bSum += px and 0xFF
                }
            }
            val avg = if (visible > 0) {
                doubleArrayOf(rSum / visible, gSum / visible, bSum / visible)
            } else {
                doubleArrayOf(0.0, 0.0, 0.0)
            }
            return Triple(visible, visible.toDouble() / pixels.size, avg)
        }

        val (defaultVisible, _, defaultAvg) = summarize(VibePalette.DEFAULT)
        val (greenVisible, _, greenAvg) = summarize(VibePalette.fromRgb(RgbColor(r = 30, g = 215, b = 96)))
        val (winterVisible, _, winterAvg) = summarize(VibePalette.winterFromRgb(RgbColor(r = 230, g = 90, b = 45)))

        assertTrue(defaultVisible > 2_000, "Default static Wave must render visible Wave pixels, got $defaultVisible")
        assertTrue(greenVisible > 2_000, "Adaptive track static Wave must render visible Wave pixels, got $greenVisible")
        assertTrue(winterVisible > 2_000, "Winter static Wave must render visible Wave pixels, got $winterVisible")

        val defaultVsGreen = abs(defaultAvg[0] - greenAvg[0]) + abs(defaultAvg[1] - greenAvg[1]) + abs(defaultAvg[2] - greenAvg[2])
        val defaultVsWinter = abs(defaultAvg[0] - winterAvg[0]) + abs(defaultAvg[1] - winterAvg[1]) + abs(defaultAvg[2] - winterAvg[2])
        val greenVsWinter = abs(greenAvg[0] - winterAvg[0]) + abs(greenAvg[1] - winterAvg[1]) + abs(greenAvg[2] - winterAvg[2])

        assertTrue(defaultVsGreen > 25.0, "Track color palette must produce distinct Wave colors (diff=$defaultVsGreen)")
        assertTrue(defaultVsWinter > 25.0, "Winter palette must produce distinct Wave colors (diff=$defaultVsWinter)")
        assertTrue(greenVsWinter > 25.0, "Winter palette must remain distinct from green track palette (diff=$greenVsWinter)")
    }

    @Test
    fun lightModeWaveSettlesWithZeroOngoingAnimationFrames() {
        val accentRgb = RgbColor(r = 90, g = 140, b = 250)
        val expectedPalette = VibePalette.fromRgb(accentRgb)
        val scene = ImageComposeScene(width = 320, height = 240, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                OriginalWaveVibeCanvas(
                    accentRgb = accentRgb,
                    isPlaying = true,
                    likePulseCount = 0,
                    beatSharpnessPercent = 50,
                    beatReactive = false,
                    centerXFraction = 0.5f,
                    centerYFraction = 0.5f,
                    active = true,
                    lightMode = true,
                )
            }
        }
        try {
            var frameTimeNs = 0L
            val deadlineNs = System.nanoTime() + 5_000_000_000L
            // Wait deterministically until the single background Dispatchers.Default render populates the cache.
            while (StaticWaveBitmapCache.get(expectedPalette) == null && System.nanoTime() < deadlineNs) {
                frameTimeNs += 100_000_000L
                scene.render(frameTimeNs).close()
                Thread.sleep(10)
            }
            assertTrue(
                StaticWaveBitmapCache.get(expectedPalette) != null,
                "Light mode Wave must populate the static bitmap cache",
            )
            // Drain the single draw invalidation triggered by the rendered bitmap landing.
            while (scene.hasInvalidations() && System.nanoTime() < deadlineNs) {
                frameTimeNs += 100_000_000L
                scene.render(frameTimeNs).close()
                Thread.sleep(10)
            }
            assertFalse(scene.hasInvalidations(), "Light mode Wave must settle with zero ongoing animation frames")
            repeat(4) {
                frameTimeNs += 100_000_000L
                scene.render(frameTimeNs).close()
            }
            assertFalse(scene.hasInvalidations(), "Light mode Wave must remain completely idle across subsequent renders")
        } finally {
            scene.close()
        }
    }
}
