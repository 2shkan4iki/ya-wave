package com.yawave.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowState
import com.yawave.app.ui.state.AppStore
import java.awt.Window

/** Keep the same composition and player alive when the desktop window is hidden. */
class DesktopWindowController(
    private val state: WindowState,
    private var runInBackground: Boolean,
    private var language: String,
    private val exit: () -> Unit,
) {
    var visible by mutableStateOf(true)
        private set
    var window: Window? = null
    private var store: AppStore? = null
    val tray = DesktopTray(
        onShow = ::show,
        onExit = exit,
        onUnavailable = { if (!visible) show() },
    ).apply { bind(null, language) }

    fun bind(store: AppStore?) {
        // Keep the latest preferences on the login screen after logout.
        this.store?.state?.value?.let {
            runInBackground = it.runInBackground
            language = it.lang
        }
        this.store = store
        tray.bind(store, language)
    }

    fun requestClose(trayAvailable: Boolean = tray.isAvailable) {
        if (trayAvailable && (store?.state?.value?.runInBackground ?: runInBackground)) {
            visible = false
        } else {
            exit()
        }
    }

    fun show() {
        state.isMinimized = false
        visible = true
        window?.takeIf { it.isShowing }?.apply {
            toFront()
            requestFocus()
        }
    }
}
