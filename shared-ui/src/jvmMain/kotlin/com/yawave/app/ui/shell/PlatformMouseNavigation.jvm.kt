package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent

internal fun classifyAwtMouseNavButton(button: Int): MouseNavDirection? = when (button) {
    4, 8 -> MouseNavDirection.Back
    5, 9 -> MouseNavDirection.Forward
    else -> null
}

@Composable
internal actual fun PlatformMouseNavigationEffect(
    onBack: () -> Unit,
    onForward: () -> Unit,
) {
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnForward by rememberUpdatedState(onForward)

    DisposableEffect(Unit) {
        if (GraphicsEnvironment.isHeadless()) {
            return@DisposableEffect onDispose {}
        }
        val listener = AWTEventListener { event ->
            if (event !is MouseEvent || event.id != MouseEvent.MOUSE_PRESSED || event.isConsumed) return@AWTEventListener
            when (classifyAwtMouseNavButton(event.button)) {
                MouseNavDirection.Back -> {
                    event.consume()
                    currentOnBack()
                }
                MouseNavDirection.Forward -> {
                    event.consume()
                    currentOnForward()
                }
                null -> Unit
            }
        }
        val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
        runCatching { toolkit?.addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK) }
        onDispose {
            runCatching { toolkit?.removeAWTEventListener(listener) }
        }
    }
}
