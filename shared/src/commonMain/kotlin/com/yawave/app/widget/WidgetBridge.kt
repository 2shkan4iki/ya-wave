package com.yawave.app.widget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Compact descriptor for a quick-launch tile displayed in the home screen widget.
 */
data class WidgetQuickItem(
    val id: String,
    val title: String,
    val target: String,
    val coverUrl: String?,
    val kind: String,
)

/**
 * Playback or navigation command triggered from a home screen widget.
 */
sealed interface WidgetCommand {
    data object PlayPause : WidgetCommand
    data object Next : WidgetCommand
    data object ToggleLike : WidgetCommand
    data class PlayTarget(val target: String, val title: String) : WidgetCommand
}

/**
 * Process-wide bus for widget actions. Holds the latest pending command so cold-start
 * widget clicks execute immediately once [com.yawave.app.ui.state.AppStore] is ready.
 */
object WidgetCommandBus {
    private val _pendingCommand = MutableStateFlow<WidgetCommand?>(null)
    val pendingCommand: StateFlow<WidgetCommand?> = _pendingCommand.asStateFlow()

    fun emit(command: WidgetCommand) {
        _pendingCommand.value = command
    }

    fun consume(expected: WidgetCommand? = null): WidgetCommand? {
        val current = _pendingCommand.value ?: return null
        if (expected != null && current != expected) return null
        _pendingCommand.value = null
        return current
    }
}

/**
 * Platform bridge for forwarding quick-launch items to home screen widgets.
 */
expect object WidgetBridge {
    fun updateQuickItems(items: List<WidgetQuickItem>)
}
