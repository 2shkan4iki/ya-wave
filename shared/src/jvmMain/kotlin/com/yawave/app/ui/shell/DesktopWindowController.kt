package com.yawave.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowState
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.DeepLinkBus
import java.awt.EventQueue
import java.awt.Window
import java.util.concurrent.Executor
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class WindowsShellSnapshot(
    val toolbar: TaskbarToolbarState,
    val tooltip: String,
    val progress: TaskbarDownloadProgress?,
)

private fun buildWindowsShellSnapshot(state: AppUiState): WindowsShellSnapshot {
    val metadata = buildPlatformMediaMetadata(state.player)
    return WindowsShellSnapshot(
        toolbar = TaskbarToolbarState(
            isPlaying = metadata?.isPlaying == true,
            canGoPrevious = metadata?.canGoPrevious == true,
            canGoNext = metadata?.canGoNext == true,
            language = state.lang,
        ),
        tooltip = formatTaskbarTooltip(metadata),
        progress = computeTaskbarDownloadProgress(state),
    )
}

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

    val nativeChrome = WindowsWindowChromeController()

    val tray = DesktopTray(
        onShow = ::show,
        onExit = exit,
        onUnavailable = { if (!visible) show() },
    ).apply { bind(null, language) }

    private val taskbar = WindowsTaskbarController(
        onPrev = { store?.prevTrack() },
        onPlayPause = { store?.togglePlayPause() },
        onNext = { store?.nextTrack() },
    )

    private var store: AppStore? = null
    private var shellUpdates: Job? = null
    private var jumpListJob: Job? = null
    private var lastJumpListLang: String? = null
    private val pendingCommands = ArrayDeque<WindowsLaunchCommand>()

    fun attachWindow(window: Window, installNativeChrome: Boolean): Boolean {
        this.window = window
        if (!installNativeChrome || !isWindowsShellOs()) return false

        val active = nativeChrome.install(
            window = window,
            onTaskbarButtonCreated = { taskbar.onTaskbarButtonCreated() },
            onCommand = { wParam, _ -> taskbar.handleCommand(wParam) },
            onCopyData = { _, lParam ->
                val payload = parseCopyDataLaunchPayload(lParam) ?: return@install false
                SwingUtilities.invokeLater {
                    handleLaunchArgs(payload.toTypedArray())
                }
                true
            },
            onNcDestroy = { taskbar.dispose() },
        )

        nativeChrome.frameHandle()?.let { hwnd ->
            taskbar.attach(hwnd)
            val snap = store?.state?.value?.let(::buildWindowsShellSnapshot)
            if (snap != null) {
                taskbar.updateState(snap.toolbar, snap.tooltip, snap.progress)
            } else {
                taskbar.updateState(
                    TaskbarToolbarState(
                        isPlaying = false,
                        canGoPrevious = false,
                        canGoNext = false,
                        language = language,
                    ),
                    "YaWave",
                    null,
                )
            }
        }
        refreshJumpListIfNeeded(language)
        return active
    }

    fun detachWindow() {
        taskbar.dispose()
        nativeChrome.dispose()
        window = null
    }

    fun bind(store: AppStore?) {
        // Keep the latest preferences on the login screen after logout.
        this.store?.state?.value?.let {
            runInBackground = it.runInBackground
            language = it.lang
        }
        this.store = store
        tray.bind(store, language)
        observeShellState()
        if (store != null) {
            flushPendingCommands(store)
        } else {
            refreshJumpListIfNeeded(language)
        }
    }

    fun handleLaunchArgs(args: Array<String>) {
        val commands = parseWindowsLaunchCommands(args.toList())
        for (command in commands) {
            executeLaunchCommand(command)
        }
    }

    private fun executeLaunchCommand(command: WindowsLaunchCommand) {
        when (command) {
            WindowsLaunchCommand.ShowWindow -> show()
            WindowsLaunchCommand.JumpWave -> {
                show()
                val activeStore = store
                if (activeStore != null) {
                    activeStore.navigate(AppRoute.Wave)
                } else {
                    pendingCommands.addLast(command)
                }
            }
            WindowsLaunchCommand.JumpLikes -> {
                show()
                val activeStore = store
                if (activeStore != null) {
                    activeStore.openTarget("likes", stringsForLang(language).likesTitle)
                } else {
                    pendingCommands.addLast(command)
                }
            }
            WindowsLaunchCommand.PlayPause -> {
                val activeStore = store
                if (activeStore != null) {
                    activeStore.togglePlayPause()
                } else {
                    pendingCommands.addLast(command)
                }
            }
            WindowsLaunchCommand.NextTrack -> {
                val activeStore = store
                if (activeStore != null) {
                    activeStore.nextTrack()
                } else {
                    pendingCommands.addLast(command)
                }
            }
            is WindowsLaunchCommand.DeepLink -> {
                show()
                DeepLinkBus.emit(command.url)
            }
        }
    }

    private fun flushPendingCommands(activeStore: AppStore) {
        while (pendingCommands.isNotEmpty()) {
            when (val cmd = pendingCommands.removeFirst()) {
                WindowsLaunchCommand.JumpWave -> activeStore.navigate(AppRoute.Wave)
                WindowsLaunchCommand.JumpLikes -> activeStore.openTarget("likes", stringsForLang(language).likesTitle)
                WindowsLaunchCommand.PlayPause -> activeStore.togglePlayPause()
                WindowsLaunchCommand.NextTrack -> activeStore.nextTrack()
                WindowsLaunchCommand.ShowWindow -> show()
                is WindowsLaunchCommand.DeepLink -> DeepLinkBus.emit(cmd.url)
            }
        }
    }

    private fun observeShellState() {
        shellUpdates?.cancel()
        shellUpdates = null

        val activeStore = store
        if (activeStore == null) {
            taskbar.updateState(
                TaskbarToolbarState(false, false, false, language),
                "YaWave",
                null,
            )
            return
        }

        if (!isWindowsShellOs()) return

        val edt = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
        shellUpdates = CoroutineScope(edt).launch {
            activeStore.state
                .map(::buildWindowsShellSnapshot)
                .distinctUntilChanged()
                .collect { snap ->
                    language = snap.toolbar.language
                    taskbar.updateState(snap.toolbar, snap.tooltip, snap.progress)
                    refreshJumpListIfNeeded(snap.toolbar.language)
                }
        }
    }

    private fun refreshJumpListIfNeeded(lang: String) {
        if (!isWindowsShellOs()) return
        if (lastJumpListLang == lang) return
        lastJumpListLang = lang
        jumpListJob?.cancel()
        jumpListJob = CoroutineScope(Dispatchers.IO).launch {
            registerWindowsJumpList(lang)
        }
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
        val wasHidden = !visible
        visible = true
        val w = window
        if (w != null && w.isShowing) {
            w.toFront()
            w.requestFocus()
        } else if (w != null && wasHidden) {
            SwingUtilities.invokeLater {
                window?.takeIf { it.isShowing }?.apply {
                    toFront()
                    requestFocus()
                }
            }
        }
    }

    fun dispose() {
        shellUpdates?.cancel()
        shellUpdates = null
        jumpListJob?.cancel()
        jumpListJob = null
        detachWindow()
        tray.dispose()
    }
}
