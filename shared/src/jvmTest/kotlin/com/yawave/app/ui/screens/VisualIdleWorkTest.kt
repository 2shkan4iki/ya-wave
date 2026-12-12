package com.yawave.app.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.components.rememberAuraClock
import com.yawave.app.ui.shell.FullscreenPlayer
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.WaveUiState
import com.yawave.app.ui.theme.YaWaveTheme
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
}
