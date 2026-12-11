package com.yawave.app.ui.shell

import androidx.compose.ui.input.pointer.PointerEvent

internal expect fun PointerEvent.platformMouseNavDirection(): MouseNavDirection?

internal expect fun PointerEvent.isPrimaryPointerPress(): Boolean
