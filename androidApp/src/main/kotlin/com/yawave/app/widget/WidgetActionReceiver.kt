package com.yawave.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yawave.app.MainActivity
import com.yawave.app.audio.MediaPlaybackBridge

/**
 * Receives button and quick-tile taps from YaWave home screen widgets.
 * Executes immediately when the app process has an active store, or cold-starts
 * [MainActivity] with the pending command queued in [WidgetCommandBus].
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val handler = MediaPlaybackBridge.controlHandler

        when (action) {
            ACTION_PLAY_PAUSE -> {
                if (handler != null) {
                    if (MediaPlaybackBridge.latestSnapshot != null) {
                        handler.onTogglePlayPause()
                    } else {
                        WidgetCommandBus.emit(WidgetCommand.PlayPause)
                    }
                } else {
                    dispatchColdStart(context, WidgetCommand.PlayPause, action)
                }
            }

            ACTION_NEXT -> {
                if (handler != null) {
                    if (MediaPlaybackBridge.latestSnapshot != null) {
                        handler.onNext()
                    } else {
                        WidgetCommandBus.emit(WidgetCommand.Next)
                    }
                } else {
                    dispatchColdStart(context, WidgetCommand.Next, action)
                }
            }

            ACTION_TOGGLE_LIKE -> {
                if (handler != null) {
                    handler.onToggleLike()
                } else {
                    dispatchColdStart(context, WidgetCommand.ToggleLike, action)
                }
            }

            ACTION_PLAY_TARGET -> {
                val target = intent.getStringExtra(EXTRA_TARGET)?.trim().orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE)?.trim().orEmpty()
                if (target.isEmpty()) return
                val cmd = WidgetCommand.PlayTarget(target = target, title = title)
                if (handler != null) {
                    WidgetCommandBus.emit(cmd)
                } else {
                    dispatchColdStart(context, cmd, action, target = target, title = title)
                }
            }
        }
    }

    private fun dispatchColdStart(
        context: Context,
        command: WidgetCommand,
        action: String,
        target: String? = null,
        title: String? = null,
    ) {
        WidgetCommandBus.emit(command)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WIDGET_ACTION, action)
            if (target != null) putExtra(EXTRA_TARGET, target)
            if (title != null) putExtra(EXTRA_TITLE, title)
        }
        runCatching { context.startActivity(launchIntent) }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.yawave.app.widget.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "com.yawave.app.widget.ACTION_NEXT"
        const val ACTION_TOGGLE_LIKE = "com.yawave.app.widget.ACTION_TOGGLE_LIKE"
        const val ACTION_PLAY_TARGET = "com.yawave.app.widget.ACTION_PLAY_TARGET"

        const val EXTRA_WIDGET_ACTION = "com.yawave.app.widget.EXTRA_WIDGET_ACTION"
        const val EXTRA_TARGET = "com.yawave.app.widget.EXTRA_TARGET"
        const val EXTRA_TITLE = "com.yawave.app.widget.EXTRA_TITLE"

        fun commandFromIntent(intent: Intent?): WidgetCommand? {
            val action = intent?.getStringExtra(EXTRA_WIDGET_ACTION) ?: return null
            return when (action) {
                ACTION_PLAY_PAUSE -> WidgetCommand.PlayPause
                ACTION_NEXT -> WidgetCommand.Next
                ACTION_TOGGLE_LIKE -> WidgetCommand.ToggleLike
                ACTION_PLAY_TARGET -> {
                    val target = intent.getStringExtra(EXTRA_TARGET)?.trim().orEmpty()
                    if (target.isEmpty()) null
                    else WidgetCommand.PlayTarget(
                        target = target,
                        title = intent.getStringExtra(EXTRA_TITLE)?.trim().orEmpty(),
                    )
                }
                else -> null
            }
        }
    }
}
