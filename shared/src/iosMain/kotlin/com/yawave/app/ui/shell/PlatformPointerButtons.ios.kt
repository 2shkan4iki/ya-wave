package com.yawave.app.ui.shell

import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed

internal actual fun PointerEvent.platformMouseNavDirection(): MouseNavDirection? = when {
    buttons.isBackPressed -> MouseNavDirection.Back
    buttons.isForwardPressed -> MouseNavDirection.Forward
    else -> null
}

internal actual fun PointerEvent.isPrimaryPointerPress(): Boolean =
    buttons.isPrimaryPressed || changes.any { it.type == PointerType.Touch }
