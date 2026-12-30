package com.yawave.app.ui.wave

import androidx.compose.animation.core.Animatable
import com.yawave.app.network.model.Track
import com.yawave.app.ui.shell.InteractiveTrackSwipeController
import com.yawave.app.ui.shell.resolveAdjacentTrack
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WavePauseDampingAndSwipeTest {

    @Test
    fun vibeWorkerStateSmoothlyBloomsOnResumeAndDampsOnPause() {
        val state = VibeWorkerState(initialTime = 10.0)
        val uniforms = VibeUniforms()

        // Initially settled paused state
        assertFalse(state.isTransitioning)
        assertTrue(abs(state.pauseOpacityFactor - 0.34f) < 1e-4f)
        assertTrue(abs(state.pauseScaleFactor - 0.86f) < 1e-4f)

        // Resume triggers smooth transition
        state.setPlaying(true)
        assertTrue(state.isTransitioning)

        state.step(50.0, uniforms, beatLevel = 0.85f, beatReactive = true)
        assertTrue(state.pauseOpacityFactor > 0.34f && state.pauseOpacityFactor < 1f)
        assertTrue(state.pauseScaleFactor > 0.86f && state.pauseScaleFactor < 1f)
        assertTrue(uniforms.audio[0] > 0f && uniforms.audio[0] < 0.9f)

        // After 500ms+ it settles cleanly at playing peak
        repeat(15) { state.step(40.0, uniforms, beatLevel = 0.85f, beatReactive = true) }
        assertFalse(state.isTransitioning)
        assertTrue(abs(state.pauseOpacityFactor - 1f) < 1e-4f)
        assertTrue(abs(state.pauseScaleFactor - 1f) < 1e-4f)
        val playingAudio = uniforms.audio[0]
        assertTrue(playingAudio > 0.6f)

        // Pause damps smoothly instead of snapping
        state.setPlaying(false)
        assertTrue(state.isTransitioning)

        state.step(40.0, uniforms, beatLevel = 1.0f, beatReactive = true)
        val audioAfter40 = uniforms.audio[0]
        val opacityAfter40 = state.pauseOpacityFactor
        val scaleAfter40 = state.pauseScaleFactor
        assertTrue(audioAfter40 > 0f && audioAfter40 < playingAudio)
        assertTrue(opacityAfter40 > 0.34f && opacityAfter40 < 1f)
        assertTrue(scaleAfter40 > 0.86f && scaleAfter40 < 1f)

        // Monotonic further damping at midpoint
        repeat(7) { state.step(40.0, uniforms, beatLevel = 1.0f, beatReactive = true) }
        assertTrue(uniforms.audio[0] < audioAfter40)
        assertTrue(state.pauseOpacityFactor < opacityAfter40)
        assertTrue(state.pauseScaleFactor < scaleAfter40)

        // Settles cleanly after ~750ms
        repeat(15) { state.step(40.0, uniforms, beatLevel = 1.0f, beatReactive = true) }
        assertFalse(state.isTransitioning)
        assertTrue(abs(state.pauseOpacityFactor - 0.34f) < 1e-4f)
        assertTrue(abs(state.pauseScaleFactor - 0.86f) < 1e-4f)
        assertEquals(0f, uniforms.audio[0])
        assertEquals(0f, uniforms.audio[1])
        assertEquals(0f, uniforms.audio[2])
    }

    @Test
    fun resolveAdjacentTrackHandlesBoundsRepeatTrailerAndWave() {
        val t1 = Track(id = "1", title = "One")
        val t2 = Track(id = "2", title = "Two")
        val t3 = Track(id = "3", title = "Three")
        val queue = listOf(t1, t2, t3)

        // Empty / out of bounds
        assertNull(resolveAdjacentTrack(PlayerUiState(), -1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = -1), 1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 5), -1))

        // Middle of queue
        val middle = PlayerUiState(queue = queue, index = 1)
        assertEquals(t1, resolveAdjacentTrack(middle, -1))
        assertEquals(t3, resolveAdjacentTrack(middle, 1))
        assertNull(resolveAdjacentTrack(middle, 0))

        // Edges with RepeatMode.Off
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 0, repeatMode = RepeatMode.Off), -1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 2, repeatMode = RepeatMode.Off), 1))

        // Edges with RepeatMode.All
        assertEquals(t3, resolveAdjacentTrack(PlayerUiState(queue = queue, index = 0, repeatMode = RepeatMode.All), -1))
        assertEquals(t1, resolveAdjacentTrack(PlayerUiState(queue = queue, index = 2, repeatMode = RepeatMode.All), 1))

        // Single track queue never wraps
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = listOf(t1), index = 0, repeatMode = RepeatMode.All), -1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = listOf(t1), index = 0, repeatMode = RepeatMode.All), 1))

        // Trailer mode disables wrapping
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 0, repeatMode = RepeatMode.All, trailerMode = true), -1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 2, repeatMode = RepeatMode.All, trailerMode = true), 1))

        // Wave queue does not wrap forward on RepeatMode.All (but wraps backward matching spec)
        assertEquals(t3, resolveAdjacentTrack(PlayerUiState(queue = queue, index = 0, repeatMode = RepeatMode.All, isWaveQueue = true), -1))
        assertNull(resolveAdjacentTrack(PlayerUiState(queue = queue, index = 2, repeatMode = RepeatMode.All, isWaveQueue = true), 1))
    }

    @Test
    fun effectiveOffsetXReturnsZeroImmediatelyWhenCommittingToNewTrack() {
        val controller = InteractiveTrackSwipeController(Animatable(-180f))

        // Normal (non-committing) state always returns raw offsetX
        assertEquals(-180f, controller.effectiveOffsetX("t1"))
        assertEquals(-180f, controller.effectiveOffsetX("t2"))

        // While committing on the same track, keep showing the outgoing slide offset
        controller.isCommitting = true
        controller.committedTrackId = "t1"
        assertEquals(-180f, controller.effectiveOffsetX("t1"))

        // As soon as the track changes (before LaunchedEffect resets offsetX), snap visually to 0f
        assertEquals(0f, controller.effectiveOffsetX("t2"))
        assertEquals(0f, controller.effectiveOffsetX(null))

        // Same rule when committing from a null track id
        controller.committedTrackId = null
        assertEquals(-180f, controller.effectiveOffsetX(null))
        assertEquals(0f, controller.effectiveOffsetX("t2"))

        // After resetImmediate(), offsetX is exposed normally again
        controller.resetImmediate()
        assertFalse(controller.isCommitting)
        assertNull(controller.committedTrackId)
        assertEquals(-180f, controller.effectiveOffsetX("t2"))
    }
}
