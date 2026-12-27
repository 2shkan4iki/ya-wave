package com.yawave.app.ui.shell

import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractiveCoverSpinTest {
    @Test
    fun progressIsZeroAtRestAndLinearWhenAllowed() {
        assertEquals(0f, computeInteractiveCoverSpinProgress(0f, 100f, canSpinInDirection = true), 0.0001f)
        assertEquals(0.25f, computeInteractiveCoverSpinProgress(-25f, 100f, canSpinInDirection = true), 0.0001f)
        assertEquals(0.75f, computeInteractiveCoverSpinProgress(75f, 100f, canSpinInDirection = true), 0.0001f)
        assertEquals(2.2f, computeInteractiveCoverSpinProgress(220f, 100f, canSpinInDirection = true), 0.0001f)
        assertEquals(
            MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
            computeInteractiveCoverSpinProgress(1500f, 100f, canSpinInDirection = true),
            0.0001f,
        )
        // Safe span floor prevents division by zero or negative spans.
        assertEquals(5f, computeInteractiveCoverSpinProgress(5f, 0f, canSpinInDirection = true), 0.0001f)
        assertEquals(
            MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
            computeInteractiveCoverSpinProgress(50f, 0f, canSpinInDirection = true),
            0.0001f,
        )
    }

    @Test
    fun evaluateInteractiveCoverSpinUnmirroredMultiTurn() {
        val points = listOf(0f, 0.25f, 0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 5.0f)
        val expectedIncoming = listOf(false, false, true, true, false, false, true, true, true)
        for (dir in listOf(MiniPlayerCoverSpinDirection.Left, MiniPlayerCoverSpinDirection.Right)) {
            val sign = if (dir == MiniPlayerCoverSpinDirection.Left) -1f else 1f
            for ((index, p) in points.withIndex()) {
                val frame = evaluateInteractiveCoverSpin(p, dir)
                assertTrue(
                    frame.rotationYDeg in -90f..90f,
                    "rotationYDeg out of bounds for p=$p dir=$dir: ${frame.rotationYDeg}",
                )
                assertEquals(expectedIncoming[index], frame.showIncoming, "showIncoming mismatch for p=$p dir=$dir")
                assertTrue(frame.scale in 0.85f..1.0001f, "scale out of bounds for p=$p: ${frame.scale}")
                if (p == p.toInt().toFloat()) {
                    assertEquals(0f, frame.rotationYDeg, 0.0001f, "integer half-turn must land at 0° for p=$p")
                    assertEquals(1f, frame.scale, 0.0001f, "integer half-turn must have scale 1f for p=$p")
                }
            }
            // Quarter-turn rotates toward dir sign.
            assertEquals(sign * 45f, evaluateInteractiveCoverSpin(0.25f, dir).rotationYDeg, 0.001f)
            assertEquals(sign * 45f, evaluateInteractiveCoverSpin(2.25f, dir).rotationYDeg, 0.001f)
            // Half-turn edge dip reaches minimum scale 0.86f.
            assertEquals(0.86f, evaluateInteractiveCoverSpin(0.5f, dir).scale, 0.001f)
            assertEquals(0.86f, evaluateInteractiveCoverSpin(1.5f, dir).scale, 0.001f)
            assertEquals(0.86f, evaluateInteractiveCoverSpin(2.5f, dir).scale, 0.001f)
        }
    }

    @Test
    fun computeMultiTurnCommitTargetLandsOnOddHalfTurns() {
        // Slow drag -> 1f
        assertEquals(1f, computeMultiTurnCommitTarget(currentProgress = 0.45f, directionalVelocity = 0.4f), 0.0001f)
        // Normal flick -> 3f
        assertEquals(3f, computeMultiTurnCommitTarget(currentProgress = 0.45f, directionalVelocity = 1.5f), 0.0001f)
        // Brisk flick -> 5f
        assertEquals(5f, computeMultiTurnCommitTarget(currentProgress = 0.45f, directionalVelocity = 3.2f), 0.0001f)
        // Hard flick -> 7f
        assertEquals(7f, computeMultiTurnCommitTarget(currentProgress = 0.45f, directionalVelocity = 6.0f), 0.0001f)
        // Multi-turn manual drags land on next odd half-turn.
        assertEquals(3f, computeMultiTurnCommitTarget(currentProgress = 2.2f, directionalVelocity = 0.2f), 0.0001f)
        assertEquals(5f, computeMultiTurnCommitTarget(currentProgress = 3.2f, directionalVelocity = 0.2f), 0.0001f)
        // Always odd and capped at MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS.
        val capped = computeMultiTurnCommitTarget(currentProgress = 8.4f, directionalVelocity = 12f)
        assertEquals(MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS, capped, 0.0001f)
        assertEquals(1, capped.toInt() % 2)
        // Even maxHalfTurns still yields odd target.
        assertEquals(
            7f,
            computeMultiTurnCommitTarget(currentProgress = 8.4f, directionalVelocity = 12f, maxHalfTurns = 8f),
            0.0001f,
        )
    }

    @Test
    fun interactiveSpinButtonLiftOscillatesSmoothly() {
        assertEquals(0f, computeInteractiveSpinButtonLift(0f), 0.0001f)
        assertEquals(1f, computeInteractiveSpinButtonLift(0.5f), 0.0001f)
        assertEquals(0f, computeInteractiveSpinButtonLift(1f), 0.0001f)
        assertEquals(1f, computeInteractiveSpinButtonLift(1.5f), 0.0001f)
        assertEquals(0f, computeInteractiveSpinButtonLift(2f), 0.0001f)
    }

    @Test
    fun progressRubberBandsAndCapsWhenBlocked() {
        assertEquals(0f, computeInteractiveCoverSpinProgress(0f, 100f, canSpinInDirection = false), 0.0001f)
        assertEquals(0.05f, computeInteractiveCoverSpinProgress(-20f, 100f, canSpinInDirection = false), 0.0001f)
        assertEquals(0.16f, computeInteractiveCoverSpinProgress(100f, 100f, canSpinInDirection = false), 0.0001f)
        assertEquals(0.16f, computeInteractiveCoverSpinProgress(-500f, 100f, canSpinInDirection = false), 0.0001f)
    }

    @Test
    fun commitRespectsBlockedDirection() {
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 1f,
                velocityXPxPerSec = -2000f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = false,
            ),
        )
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 1f,
                velocityXPxPerSec = 2000f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = false,
            ),
        )
    }

    @Test
    fun commitUsesDistanceThreshold() {
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 0.35f,
                velocityXPxPerSec = 0f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.36f,
                velocityXPxPerSec = 0f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.36f,
                velocityXPxPerSec = 0f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = true,
            ),
        )
    }

    @Test
    fun commitUsesFastFlickInSpinDirection() {
        // Left spin (next) requires negative velocityX.
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.10f,
                velocityXPxPerSec = -420f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 0.09f,
                velocityXPxPerSec = -800f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        // Right spin (prev) requires positive velocityX.
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.12f,
                velocityXPxPerSec = 420f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = true,
            ),
        )
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 0.12f,
                velocityXPxPerSec = 419f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = true,
            ),
        )
    }

    @Test
    fun backwardFlickCancelsUnlessPastSeventyPercent() {
        // Left spin flicked back right (+velocityX) cancels below 0.70f.
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 0.69f,
                velocityXPxPerSec = 320f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.70f,
                velocityXPxPerSec = 900f,
                direction = MiniPlayerCoverSpinDirection.Left,
                canSpinInDirection = true,
            ),
        )
        // Right spin flicked back left (-velocityX) cancels below 0.70f.
        assertFalse(
            shouldCommitInteractiveCoverSpin(
                progress = 0.50f,
                velocityXPxPerSec = -320f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = true,
            ),
        )
        assertTrue(
            shouldCommitInteractiveCoverSpin(
                progress = 0.70f,
                velocityXPxPerSec = -900f,
                direction = MiniPlayerCoverSpinDirection.Right,
                canSpinInDirection = true,
            ),
        )
    }

    @Test
    fun resolveAdjacentQueueTrackHandlesBoundsRepeatAndTrailer() {
        val t1 = Track(id = "1", title = "One")
        val t2 = Track(id = "2", title = "Two")
        val t3 = Track(id = "3", title = "Three")
        val queue = listOf(t1, t2, t3)

        val atStartOff = PlayerUiState(queue = queue, index = 0, repeatMode = RepeatMode.Off)
        assertNull(resolveAdjacentQueueTrack(atStartOff, -1))
        assertEquals(t2, resolveAdjacentQueueTrack(atStartOff, +1))

        val atStartAll = atStartOff.copy(repeatMode = RepeatMode.All)
        assertEquals(t3, resolveAdjacentQueueTrack(atStartAll, -1))
        assertEquals(t2, resolveAdjacentQueueTrack(atStartAll, +1))

        val atEndAll = atStartAll.copy(index = 2)
        assertEquals(t2, resolveAdjacentQueueTrack(atEndAll, -1))
        assertEquals(t1, resolveAdjacentQueueTrack(atEndAll, +1))

        val atEndWave = atEndAll.copy(isWaveQueue = true)
        assertEquals(t2, resolveAdjacentQueueTrack(atEndWave, -1))
        assertNull(resolveAdjacentQueueTrack(atEndWave, +1))

        val trailer = atStartAll.copy(index = 1, trailerMode = true)
        assertNull(resolveAdjacentQueueTrack(trailer, -1))
        assertNull(resolveAdjacentQueueTrack(trailer, +1))
    }
}
