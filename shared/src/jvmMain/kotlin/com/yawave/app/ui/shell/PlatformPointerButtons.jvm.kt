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
): MouseNavDirection? {
    // Windows/Wayland: AWT button 4/5 -> PointerButton(3)/PointerButton(4) (Back/Forward).
    // Linux X11: AWT button 8/9 -> PointerButton(7)/PointerButton(8).
    val isBack = button == PointerButton.Back || button == PointerButton(7) || isBackPressed
    val isForward = button == PointerButton.Forward || button == PointerButton(8) || isForwardPressed
    return when {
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
