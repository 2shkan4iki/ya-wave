package com.yawave.app.ui.player

import androidx.compose.runtime.Immutable

enum class PlayerRepeatState {
    Off,
    All,
    One,
}

@Immutable
data class PlayerUiState(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.75f,
    val isFavorite: Boolean = false,
    val isDisliked: Boolean = false,
    val isShuffleActive: Boolean = false,
    val repeatState: PlayerRepeatState = PlayerRepeatState.Off,
    val isVideoReady: Boolean = false,
    val isLyricsActive: Boolean = false,
    val isQueueActive: Boolean = false,
    val audioQualityBadge: String? = "Lossless",
)

@Immutable
data class PlayerCallbacks(
    val onPlayPause: () -> Unit = {},
    val onNext: () -> Unit = {} ,
    val onPrevious: () -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onVolumeChange: (Float) -> Unit = {},
    val onToggleFavorite: () -> Unit = {},
    val onToggleDislike: () -> Unit = {},
    val onShareClick: () -> Unit = {},
    val onMoreClick: () -> Unit = {},
    val onToggleLyrics: () -> Unit = {},
    val onCycleRepeat: () -> Unit = {},
    val onToggleShuffle: () -> Unit = {},
    val onOutputDeviceClick: () -> Unit = {},
    val onToggleQueue: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/**
 * Formats [ms] as `m:ss` (or `-m:ss` for negative remaining time), e.g. `1:24`, `-2:41`.
 */
fun formatPlayerTime(ms: Long): String {
    val isNegative = ms < 0L
    val absMs = if (isNegative) {
        if (ms == Long.MIN_VALUE) Long.MAX_VALUE else -ms
    } else {
        ms
    }
    val totalSeconds = absMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val prefix = if (isNegative && totalSeconds > 0L) "-" else ""
    val secPadded = seconds.toString().padStart(2, '0')
    return "$prefix$minutes:$secPadded"
}
