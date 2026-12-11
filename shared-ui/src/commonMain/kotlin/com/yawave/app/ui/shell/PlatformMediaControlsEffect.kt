package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.coroutines.flow.StateFlow

/**
 * System media controls and OS global media key bindings.
 */
@Composable
internal expect fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit = {},
    onToggleLike: () -> Unit = {},
    stateFlow: StateFlow<AppUiState>? = null,
    api: YaMusicApi? = null,
)
