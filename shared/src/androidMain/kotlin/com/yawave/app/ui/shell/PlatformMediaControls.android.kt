package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.MediaTimelineState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.coroutines.flow.StateFlow

internal actual fun clearPlatformMediaCaches(): Int = 0

/**
 * No-op on Android: MediaPlaybackService owns the single active MediaSession
 * ("YaWavePlayback") with artwork, transport controls, and MediaPlaybackBridge.
 */
@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onSetRepeatMode: (RepeatMode) -> Unit,
    stateFlow: StateFlow<AppUiState>?,
    timelineFlow: StateFlow<MediaTimelineState>?,
    api: YaMusicApi?,
) = Unit
