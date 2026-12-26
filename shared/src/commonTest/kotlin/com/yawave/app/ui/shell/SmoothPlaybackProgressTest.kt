package com.yawave.app.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmoothPlaybackProgressTest {

    @Test
    fun computeTargetPlaybackProgressClampsAndHandlesInvalidDuration() {
        assertEquals(0f, computeTargetPlaybackProgress(10f, 0f))
        assertEquals(0f, computeTargetPlaybackProgress(10f, -5f))
        assertEquals(0f, computeTargetPlaybackProgress(Float.NaN, 100f))
        assertEquals(0f, computeTargetPlaybackProgress(-2f, 100f))
        assertEquals(0.25f, computeTargetPlaybackProgress(25f, 100f), 1e-6f)
        assertEquals(1f, computeTargetPlaybackProgress(120f, 100f))
    }

    @Test
    fun shouldSnapOnTrackChangePauseDragReleaseOrLargeSeek() {
        assertTrue(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = true,
                isPlaying = true,
                isDragging = false,
                justFinishedDragging = false,
                positionSec = 10f,
                displayedProgress = 0.1f,
                durationSec = 100f,
            ),
        )
        assertTrue(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = false,
                isPlaying = false,
                isDragging = false,
                justFinishedDragging = false,
                positionSec = 10f,
                displayedProgress = 0.1f,
                durationSec = 100f,
            ),
        )
        assertTrue(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = false,
                isPlaying = true,
                isDragging = true,
                justFinishedDragging = false,
                positionSec = 10f,
                displayedProgress = 0.1f,
                durationSec = 100f,
            ),
        )
        // Small drag release (< 0.5s) must still snap cleanly to committed seek position.
        assertTrue(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = false,
                isPlaying = true,
                isDragging = false,
                justFinishedDragging = true,
                positionSec = 10.2f,
                displayedProgress = 0.10f,
                durationSec = 100f,
            ),
        )
        // Normal 200ms tick or 20ms jitter does not snap.
        assertFalse(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = false,
                isPlaying = true,
                isDragging = false,
                justFinishedDragging = false,
                positionSec = 10.20f,
                displayedProgress = 0.1022f,
                durationSec = 100f,
            ),
        )
        // Large seek jump (> 0.5s) snaps immediately.
        assertTrue(
            shouldSnapSmoothPlaybackProgress(
                trackChanged = false,
                isPlaying = true,
                isDragging = false,
                justFinishedDragging = false,
                positionSec = 40f,
                displayedProgress = 0.10f,
                durationSec = 100f,
            ),
        )
    }

    @Test
    fun advanceSmoothPlaybackProgressAdvancesSmoothlyAvoidsJitterAndCapsDrift() {
        val duration = 100f
        // Advances smoothly by frame delta.
        val step1 = advanceSmoothPlaybackProgress(
            displayedProgress = 0.10f,
            positionSec = 10f,
            durationSec = duration,
            dtSec = 0.016f,
        )
        assertEquals(0.10016f, step1, 1e-6f)

        // Does not jump backward if a 200ms tick arrives 20ms behind extrapolated clock.
        val afterLateTick = advanceSmoothPlaybackProgress(
            displayedProgress = 0.1020f,
            positionSec = 10.18f,
            durationSec = duration,
            dtSec = 0.016f,
        )
        assertEquals(0.10216f, afterLateTick, 1e-6f)

        // Caps forward extrapolation at +0.40s past positionSec during buffering stall.
        val capped = advanceSmoothPlaybackProgress(
            displayedProgress = 0.1039f,
            positionSec = 10.0f,
            durationSec = duration,
            dtSec = 0.050f,
        )
        assertEquals(0.1040f, capped, 1e-6f)

        // Holds at cap without stepping backward on minor backward jitter.
        val held = advanceSmoothPlaybackProgress(
            displayedProgress = 0.1040f,
            positionSec = 9.98f,
            durationSec = duration,
            dtSec = 0.016f,
        )
        assertEquals(0.1040f, held, 1e-6f)

        // Never exceeds 1.0f at end of track.
        val endClamped = advanceSmoothPlaybackProgress(
            displayedProgress = 0.9997f,
            positionSec = 99.97f,
            durationSec = duration,
            dtSec = 0.050f,
        )
        assertEquals(1f, endClamped, 1e-6f)
    }
}
