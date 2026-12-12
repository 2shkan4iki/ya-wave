package com.yawave.app.ui.components

import androidx.compose.ui.window.PopupProperties

internal actual fun mobileBottomSheetPopupProperties(): PopupProperties =
    PopupProperties(
        focusable = true,
        clippingEnabled = false,
        usePlatformInsets = false,
    )
