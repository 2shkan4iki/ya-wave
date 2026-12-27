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
        assertEquals(1f, computeInteractiveCoverSpinProgress(220f, 100f, canSpinInDirection = true), 0.0001f)
        // Safe span floor prevents division by zero or negative spans.
        assertEquals(1f, computeInteractiveCoverSpinProgress(5f, 0f, canSpinInDirection = true), 0.0001f)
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
