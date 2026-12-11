package com.yawave.app.ui.state

import com.yawave.app.network.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class AppUiStateTest {

    @Test
    fun withoutPlaybackTickFieldsIgnoresPositionAndSleepTimerTicks() {
        val base = AppUiState(
            player = PlayerUiState(
                queue = listOf(Track(id = "1", title = "Song", durationMs = 180_000L)),
                index = 0,
                isPlaying = true,
                positionSec = 12.25f,
                sleepTimerRemainingSec = 300,
            ),
        )
        val ticked = base.copy(
            player = base.player.copy(
                positionSec = 45.75f,
                sleepTimerRemainingSec = 267,
            ),
        )

        assertNotEquals(base, ticked)
        assertEquals(base.withoutPlaybackTickFields(), ticked.withoutPlaybackTickFields())
    }

    @Test
    fun withoutPlaybackTickFieldsPreservesStructuralChanges() {
        val base = AppUiState(
            player = PlayerUiState(
                queue = listOf(
                    Track(id = "1", title = "First", durationMs = 180_000L),
                    Track(id = "2", title = "Second", durationMs = 200_000L),
                ),
                index = 0,
                isPlaying = true,
                positionSec = 10f,
            ),
        )

        val paused = base.copy(player = base.player.copy(isPlaying = false, positionSec = 10.5f))
        val nextTrack = base.copy(player = base.player.copy(index = 1, positionSec = 0f))
        val endOfTrackTimer = base.copy(player = base.player.copy(sleepTimerEndOfTrack = true))
        val liked = base.copy(likedTrackIds = setOf("1"))

        assertNotEquals(base.withoutPlaybackTickFields(), paused.withoutPlaybackTickFields())
        assertNotEquals(base.withoutPlaybackTickFields(), nextTrack.withoutPlaybackTickFields())
        assertNotEquals(base.withoutPlaybackTickFields(), endOfTrackTimer.withoutPlaybackTickFields())
        assertNotEquals(base.withoutPlaybackTickFields(), liked.withoutPlaybackTickFields())
    }
}
