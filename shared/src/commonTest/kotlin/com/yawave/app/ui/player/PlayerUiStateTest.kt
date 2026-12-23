package com.yawave.app.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PlayerUiStateTest {

    @Test
    fun formatPlayerTimeFormatsPositiveAndZero() {
        assertEquals("0:00", formatPlayerTime(0L))
        assertEquals("0:00", formatPlayerTime(999L))
        assertEquals("0:05", formatPlayerTime(5_000L))
        assertEquals("1:24", formatPlayerTime(84_000L))
        assertEquals("12:03", formatPlayerTime(723_500L))
    }

    @Test
    fun formatPlayerTimeFormatsNegativeRemainingTime() {
        assertEquals("0:00", formatPlayerTime(-500L))
        assertEquals("-0:01", formatPlayerTime(-1_000L))
        assertEquals("-2:41", formatPlayerTime(-161_000L))
        assertEquals("-10:00", formatPlayerTime(-600_000L))
    }

    @Test
    fun playerUiStateAndCallbacksHaveExpectedDefaults() {
        val state = PlayerUiState(
            trackId = "t-1",
            title = "Track",
            artist = "Artist",
        )
        assertNull(state.artworkUrl)
        assertEquals("", state.album)
        assertFalse(state.isPlaying)
        assertEquals(0.75f, state.volume)
        assertEquals(PlayerRepeatState.Off, state.repeatState)
        assertEquals("Lossless", state.audioQualityBadge)

        val callbacks = PlayerCallbacks()
        callbacks.onPlayPause()
        callbacks.onNext()
        callbacks.onPrevious()
        callbacks.onSeek(1000L)
        callbacks.onVolumeChange(0.5f)
        callbacks.onToggleFavorite()
        callbacks.onToggleDislike()
        callbacks.onShareClick()
        callbacks.onMoreClick()
        callbacks.onToggleLyrics()
        callbacks.onCycleRepeat()
        callbacks.onToggleShuffle()
        callbacks.onOutputDeviceClick()
        callbacks.onToggleQueue()
        callbacks.onDismiss()
    }
}
