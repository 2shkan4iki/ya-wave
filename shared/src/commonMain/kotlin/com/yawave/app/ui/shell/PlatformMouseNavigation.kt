package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable

/**
 * Native side mouse button handling for Back and Forward navigation.
 */
@Composable
internal expect fun PlatformMouseNavigationEffect(
    onBack: () -> Unit,
    onForward: () -> Unit,
)
