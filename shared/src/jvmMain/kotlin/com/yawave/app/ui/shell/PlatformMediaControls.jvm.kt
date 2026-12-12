package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.SystemMediaAction
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Maps raw AWT KeyEvent media key codes that Compose Desktop may not bind directly to `Key.Media*`.
 */
internal fun classifyAwtMediaKeyCode(keyCode: Int, extendedKeyCode: Int): SystemMediaAction? {
    fun match(code: Int): SystemMediaAction? = when (code) {
        // Windows VK_MEDIA_* (0xB0..0xB3)
        0xB3 -> SystemMediaAction.PlayPause
        0xB0 -> SystemMediaAction.NextTrack
        0xB1 -> SystemMediaAction.PrevTrack
        0xB2 -> SystemMediaAction.Stop
        // Linux X11 XF86Audio* keysyms (0x1008FF14..0x1008FF31)
        0x1008FF14 -> SystemMediaAction.PlayPause
        0x1008FF31 -> SystemMediaAction.Pause
        0x1008FF15 -> SystemMediaAction.Stop
        0x1008FF17 -> SystemMediaAction.NextTrack
        0x1008FF16 -> SystemMediaAction.PrevTrack
        else -> null
    }
    return match(keyCode) ?: match(extendedKeyCode)
}

@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
    stateFlow: StateFlow<AppUiState>?,
    api: YaMusicApi?,
) {
    val currentOnAction by rememberUpdatedState(onAction)
    val latestMetadata by rememberUpdatedState(metadata)

    var mprisController by remember { mutableStateOf<MprisMediaController?>(null) }

    LaunchedEffect(Unit) {
        if (GraphicsEnvironment.isHeadless()) return@LaunchedEffect
        val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
        if (!isLinux) return@LaunchedEffect

        val controller = MprisMediaController(
            callbacks = MprisCallbacks(
                onPlay = { currentOnAction(SystemMediaAction.Play, SystemMediaSource.OsMediaSession) },
                onPause = { currentOnAction(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession) },
                onPlayPause = { currentOnAction(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession) },
                onStop = { currentOnAction(SystemMediaAction.Stop, SystemMediaSource.OsMediaSession) },
                onNext = { currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession) },
                onPrevious = { currentOnAction(SystemMediaAction.PrevTrack, SystemMediaSource.OsMediaSession) },
            ),
            dispatch = { action -> SwingUtilities.invokeLater(action) },
        )
        val started = withContext(Dispatchers.IO) { controller.start() }
        if (!started) {
            controller.close()
            return@LaunchedEffect
        }
        mprisController = controller
        try {
            withContext(Dispatchers.IO) {
                controller.updateMetadata(latestMetadata)
            }
            awaitCancellation()
        } finally {
            mprisController = null
            withContext(Dispatchers.IO) {
                controller.close()
            }
        }
    }

    DisposableEffect(Unit) {
        if (GraphicsEnvironment.isHeadless()) {
            return@DisposableEffect onDispose {}
        }

        val awtListener = AWTEventListener { event ->
            if (event !is KeyEvent || event.id != KeyEvent.KEY_PRESSED || event.isConsumed) return@AWTEventListener
            val action = classifyAwtMediaKeyCode(event.keyCode, event.extendedKeyCode) ?: return@AWTEventListener
            event.consume()
            currentOnAction(action, SystemMediaSource.AwtKey)
        }
        val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
        try {
            toolkit?.addAWTEventListener(awtListener, AWTEvent.KEY_EVENT_MASK)
        } catch (_: Throwable) {
        }

        onDispose {
            try {
                toolkit?.removeAWTEventListener(awtListener)
            } catch (_: Throwable) {
            }
        }
    }

    SideEffect {
        mprisController?.updatePositionSnapshot(metadata)
    }

    LaunchedEffect(
        mprisController,
        metadata?.trackId,
        metadata?.title,
        metadata?.artists,
        metadata?.album,
        metadata?.coverUrl,
        metadata?.durationMs,
        metadata?.isPlaying,
        metadata?.canGoNext,
        metadata?.canGoPrevious,
    ) {
        val controller = mprisController ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            controller.updateMetadata(metadata)
        }
    }
}
