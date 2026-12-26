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
import java.awt.GraphicsEnvironment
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
    language: String,
    exit: () -> Unit,
) {
    @Volatile
    private var language: String = language
    private val exit: () -> Unit = exit

    var visible by mutableStateOf(true)
        private set
    var window: Window? = null

    val nativeChrome = WindowsWindowChromeController()

    val tray = DesktopTray(
        onShow = ::show,
        onExit = exit,
        onUnavailable = { if (!visible) show() },
    ).apply { bind(null, this@DesktopWindowController.language) }

    private val taskbar = WindowsTaskbarController(
        onPrev = { store?.prevTrack() },
        onPlayPause = { store?.togglePlayPause() },
        onNext = { store?.nextTrack() },
    )

    @Volatile
    private var store: AppStore? = null
    private var shellUpdates: Job? = null
    private var gameModeObserverJob: Job? = null
    private var gameModeMonitor: DesktopGameModeMonitor? = null
    private var jumpListJob: Job? = null
    private var lastJumpListLang: String? = null
    private val pendingCommands = ArrayDeque<WindowsLaunchCommand>()
    private var linuxSingleInstanceServer: LinuxSingleInstanceServer? = null
    private var linuxUnityLauncher: LinuxUnityLauncherClient? = null
    private var linuxSuspendInhibitor: LinuxSuspendInhibitor? = null
    private var linuxClientsInitialized = false
    private var linuxMediaHooksInstalled = false

    init {
        if (isLinuxDesktopOs() && !GraphicsEnvironment.isHeadless()) {
            installLinuxMediaHooks()
        }
    }

    fun startLinuxSingleInstance() {
        if (!isLinuxDesktopOs() || GraphicsEnvironment.isHeadless()) return
        if (linuxSingleInstanceServer != null) return
        linuxSingleInstanceServer = runCatching {
            LinuxSingleInstanceServer { receivedArgs ->
                SwingUtilities.invokeLater {
                    handleLaunchArgs(receivedArgs.toTypedArray())
                }
            }
        }.getOrNull()
    }

    private fun installLinuxMediaHooks() {
        linuxMediaHooksInstalled = true
        LinuxDesktopMediaHooks.onRaise = ::show
        LinuxDesktopMediaHooks.onQuit = exit
        LinuxDesktopMediaHooks.onSetVolume = { v -> store?.setVolume(v) }
        LinuxDesktopMediaHooks.volumeProvider = { store?.state?.value?.player?.volume ?: 1f }
    }

    private fun ensureLinuxClients() {
        if (linuxClientsInitialized || !isLinuxDesktopOs() || GraphicsEnvironment.isHeadless()) return
        linuxClientsInitialized = true
        linuxUnityLauncher = runCatching { LinuxUnityLauncherClient() }.getOrNull()
        linuxSuspendInhibitor = runCatching { LinuxSuspendInhibitor() }.getOrNull()
    }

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
        gameModeObserverJob?.cancel()
        gameModeObserverJob = null

        val isWindows = isWindowsShellOs()
        val isLinux = isLinuxDesktopOs() && !GraphicsEnvironment.isHeadless()

        val activeStore = store
        if (activeStore == null) {
            gameModeMonitor?.setEnabled(false)
            if (isWindows) {
                taskbar.updateState(
                    TaskbarToolbarState(false, false, false, language),
                    "YaWave",
                    null,
                )
            }
            if (isLinux) {
                val launcher = linuxUnityLauncher
                val inhibitor = linuxSuspendInhibitor
                if (launcher != null || inhibitor != null) {
                    shellUpdates = CoroutineScope(Dispatchers.IO).launch {
                        runCatching { launcher?.updateProgress(visible = false, progress = 0.0) }
                        runCatching { inhibitor?.setInhibited(active = false) }
                    }
                }
            }
            return
        }

        if (isWindows || isLinux) {
            val monitor = gameModeMonitor ?: DesktopGameModeMonitor(
                onGameModeChanged = { active ->
                    store?.setGameModeActive(active)
                },
            ).also { gameModeMonitor = it }
            gameModeObserverJob = CoroutineScope(Dispatchers.IO).launch {
                activeStore.state
                    .map { it.autoLightModeInGameMode }
                    .distinctUntilChanged()
                    .collect { enabled ->
                        monitor.setEnabled(enabled)
                        if (!enabled) {
                            activeStore.setGameModeActive(false)
                        }
                    }
            }
        }

        if (isWindows) {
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
            return
        }

        if (isLinux) {
            ensureLinuxClients()
            val launcher = linuxUnityLauncher
            val inhibitor = linuxSuspendInhibitor
            if (launcher == null && inhibitor == null) return
            shellUpdates = CoroutineScope(Dispatchers.IO).launch {
                activeStore.state
                    .map { state -> state.lang to computeTaskbarDownloadProgress(state) }
                    .distinctUntilChanged()
                    .collect { (lang, progress) ->
                        language = lang
                        val downloadActive = progress != null
                        val downloadProgress = if (progress != null && progress.total > 0L) {
                            (progress.completed.toDouble() / progress.total.toDouble()).coerceIn(0.0, 1.0)
                        } else {
                            0.0
                        }
                        runCatching { launcher?.updateProgress(visible = downloadActive, progress = downloadProgress) }
                        runCatching { inhibitor?.setInhibited(active = downloadActive) }
                    }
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
        gameModeObserverJob?.cancel()
        gameModeObserverJob = null
        runCatching { gameModeMonitor?.close() }
        gameModeMonitor = null
        jumpListJob?.cancel()
        jumpListJob = null
        runCatching { linuxSingleInstanceServer?.close() }
        linuxSingleInstanceServer = null
        runCatching { linuxUnityLauncher?.close() }
        linuxUnityLauncher = null
        runCatching { linuxSuspendInhibitor?.close() }
        linuxSuspendInhibitor = null
        linuxClientsInitialized = false
        if (linuxMediaHooksInstalled) {
            linuxMediaHooksInstalled = false
            LinuxDesktopMediaHooks.onRaise = null
            LinuxDesktopMediaHooks.onQuit = null
            LinuxDesktopMediaHooks.onSetVolume = null
            LinuxDesktopMediaHooks.volumeProvider = { 1f }
        }
        detachWindow()
        tray.dispose()
    }
}
