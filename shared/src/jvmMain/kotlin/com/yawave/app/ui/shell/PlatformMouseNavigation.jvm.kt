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
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities

private val cachedIsX11AwtToolkit: Boolean by lazy {
    if (GraphicsEnvironment.isHeadless()) {
        false
    } else {
        runCatching {
            Toolkit.getDefaultToolkit().javaClass.name.contains("XToolkit")
        }.getOrDefault(false)
    }
}

internal fun isX11AwtToolkit(): Boolean = cachedIsX11AwtToolkit

internal fun classifyAwtMouseNavButton(
    button: Int,
    isX11Toolkit: Boolean = isX11AwtToolkit(),
): MouseNavDirection? = if (isX11Toolkit) {
    // OpenJDK XToolkit (X11/XWayland) subtracts 2 in XWindow.handleButtonPressRelease
    // (skipping only vertical wheel 4/5, NOT horizontal wheel 6/7), so horizontal scroll
    // arrives as AWT 4/5 and Back/Forward (X11 8/9) arrive as AWT 6/7.
    when (button) {
        6 -> MouseNavDirection.Back
        7 -> MouseNavDirection.Forward
        else -> null
    }
} else {
    // Windows (WToolkit), macOS (LWCToolkit), and native Wayland (WLToolkit).
    when (button) {
        4 -> MouseNavDirection.Back
        5 -> MouseNavDirection.Forward
        else -> null
    }
}

internal fun dispatchAwtMouseNavEvent(
    event: AWTEvent,
    onBack: () -> Unit,
    onForward: () -> Unit,
    isX11Toolkit: Boolean = isX11AwtToolkit(),
): Boolean {
    if (event !is MouseEvent || event.isConsumed) return false
    val isNavMouseEvent = event.id == MouseEvent.MOUSE_PRESSED ||
        event.id == MouseEvent.MOUSE_RELEASED ||
        event.id == MouseEvent.MOUSE_CLICKED
    if (!isNavMouseEvent) return false
    val direction = classifyAwtMouseNavButton(event.button, isX11Toolkit) ?: return false
    event.consume()
    if (event.id == MouseEvent.MOUSE_PRESSED) {
        when (direction) {
            MouseNavDirection.Back -> onBack()
            MouseNavDirection.Forward -> onForward()
        }
    }
    return true
}

internal object PlatformMouseNavHooks {
    private val handlers = CopyOnWriteArrayList<Pair<() -> Unit, () -> Unit>>()

    fun hasHandlers(): Boolean = handlers.isNotEmpty()

    fun register(onBack: () -> Unit, onForward: () -> Unit): () -> Unit {
        val entry = onBack to onForward
        handlers.add(entry)
        return { handlers.remove(entry) }
    }

    fun dispatch(direction: MouseNavDirection) {
        if (handlers.isEmpty()) return
        val action = {
            val current = handlers.lastOrNull()
            if (current != null) {
                when (direction) {
                    MouseNavDirection.Back -> current.first()
                    MouseNavDirection.Forward -> current.second()
                }
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            action()
        } else {
            SwingUtilities.invokeLater(action)
        }
    }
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
        val unregisterNavHook = PlatformMouseNavHooks.register(
            onBack = { currentOnBack() },
            onForward = { currentOnForward() },
        )
        val listener = AWTEventListener { event ->
            dispatchAwtMouseNavEvent(
                event = event,
                onBack = { currentOnBack() },
                onForward = { currentOnForward() },
            )
        }
        val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
        runCatching { toolkit?.addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK) }
        onDispose {
            unregisterNavHook()
            runCatching { toolkit?.removeAWTEventListener(listener) }
        }
    }
}
