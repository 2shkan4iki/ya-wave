package com.yawave.app.ui.shell

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed

@OptIn(ExperimentalComposeUiApi::class)
internal fun classifyMouseNavButton(
    button: PointerButton?,
    isBackPressed: Boolean,
    isForwardPressed: Boolean,
    isX11Toolkit: Boolean = isX11AwtToolkit(),
): MouseNavDirection? = if (isX11Toolkit) {
    // OpenJDK XToolkit (X11/XWayland): AWT button 6/7 (X11 Back/Forward 8/9) maps to
    // PointerButton(5)/PointerButton(6). Ignore PointerButton.Back/Forward and
    // isBackPressed/isForwardPressed because AWT 4/5 are horizontal scroll wheel (X11 6/7).
    when (button) {
        PointerButton(5) -> MouseNavDirection.Back
        PointerButton(6) -> MouseNavDirection.Forward
        else -> null
    }
} else {
    // Windows (WToolkit), macOS (LWCToolkit), and native Wayland (WLToolkit).
    val isBack = button == PointerButton.Back || isBackPressed
    val isForward = button == PointerButton.Forward || isForwardPressed
    when {
        isBack -> MouseNavDirection.Back
        isForward -> MouseNavDirection.Forward
        else -> null
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun PointerEvent.platformMouseNavDirection(): MouseNavDirection? =
    classifyMouseNavButton(
        button = button,
        isBackPressed = buttons.isBackPressed,
        isForwardPressed = buttons.isForwardPressed,
    )

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun PointerEvent.isPrimaryPointerPress(): Boolean =
    button == PointerButton.Primary || buttons.isPrimaryPressed
