package com.yawave.app.ui.components

import androidx.compose.ui.window.PopupProperties

/**
 * Platform-specific [PopupProperties] for edge-to-edge mobile bottom sheet overlays.
 * On iOS/Skiko, `usePlatformInsets = false` is required so the popup scrim covers the
 * status bar and the sheet background extends behind the bottom home indicator.
 */
internal expect fun mobileBottomSheetPopupProperties(): PopupProperties
