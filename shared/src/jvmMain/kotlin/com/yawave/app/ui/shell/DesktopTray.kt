package com.yawave.app.ui.shell

import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.HotkeyAction
import java.awt.EventQueue
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.beans.PropertyChangeListener
import java.nio.file.Path
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal data class DesktopTrayState(
    val tooltip: String,
    val show: String,
    val previous: String,
    val playPause: String,
    val stop: String,
    val next: String,
    val like: String,
    val dislike: String,
    val volume: String,
    val exit: String,
    val canPlay: Boolean,
    val canStop: Boolean,
    val hasTrack: Boolean,
    val canGoNext: Boolean,
)

internal fun desktopTrayState(state: AppUiState?, lang: String = "ru"): DesktopTrayState {
    val strings = stringsForLang(state?.lang ?: lang)
    val english = strings.langCode == "en"
    val metadata = state?.let { buildPlatformMediaMetadata(it.player) }
    val track = metadata?.let {
        listOf(it.artists.joinToString(", "), it.title).filter(String::isNotBlank).joinToString(" — ")
    }.orEmpty()
    val volumePercent = ((state?.player?.volume ?: 0.8f) * 100f).roundToInt().coerceIn(0, 100)
    val volumeLabel = if (state?.player?.muted == true || volumePercent == 0) {
        if (english) "${strings.volume}: muted" else "${strings.volume}: без звука"
    } else {
        "${strings.volume}: $volumePercent%"
    }
    return DesktopTrayState(
        tooltip = if (track.isBlank()) "YaWave" else "YaWave · $track",
        show = if (english) "Show window" else "Показать окно",
        previous = strings.hotkeyLabel(HotkeyAction.PrevTrack),
        playPause = if (metadata?.isPlaying == true) strings.pause else strings.play,
        stop = if (english) "Stop" else "Остановить",
        next = strings.hotkeyLabel(HotkeyAction.NextTrack),
        like = if (metadata != null && metadata.trackId in state.likedTrackIds) strings.unlike else strings.like,
        dislike = if (metadata != null && metadata.trackId in state.dislikedTrackIds) {
            strings.removeFromDisliked
        } else strings.dislike,
        volume = volumeLabel,
        exit = if (english) "Exit" else "Выйти",
        canPlay = state != null,
        canStop = metadata != null || (state?.wave?.loading == true && state.wave.activeStation.isNotBlank()),
        hasTrack = metadata != null,
        canGoNext = metadata?.canGoNext == true,
    )
}

internal enum class TrayAction { Show, Previous, PlayPause, Stop, Next, Like, Dislike, ToggleMute, Exit }

internal const val TRAY_VOLUME_STEP = 0.05f

internal fun normalizeTrayScrollSteps(delta: Int): Int {
    if (delta == 0) return 0
    return if (abs(delta) >= 120) (delta / 120).coerceIn(-4, 4) else delta.sign
}

internal data class TrayEntry(val action: TrayAction?, val label: String = "", val enabled: Boolean = true)

internal fun DesktopTrayState.menuEntries() = listOf(
    TrayEntry(TrayAction.Show, show),
    TrayEntry(null),
    TrayEntry(TrayAction.Previous, previous, hasTrack),
    TrayEntry(TrayAction.PlayPause, playPause, canPlay),
    TrayEntry(TrayAction.Stop, stop, canStop),
    TrayEntry(TrayAction.Next, next, canGoNext),
    TrayEntry(null),
    TrayEntry(TrayAction.Like, like, hasTrack),
    TrayEntry(TrayAction.Dislike, dislike, hasTrack),
    TrayEntry(null),
    TrayEntry(TrayAction.ToggleMute, volume, canPlay),
    TrayEntry(null),
    TrayEntry(TrayAction.Exit, exit),
)

/** Owned by the desktop application on the AWT event thread, independently of window visibility. */
class DesktopTray(
    private val onShow: () -> Unit,
    private val onExit: () -> Unit,
    private val onUnavailable: () -> Unit = {},
) {
    private var store: AppStore? = null
    private var language = "ru"
    private var menu: TrayMenu? = null
    private var updates: Job? = null

    private var linux: LinuxTray? = null
    private var linuxAvailable = false
    private var windows: WindowsTray? = null
    private var windowsAvailable = false
    private var currentImage: Image? = null
    val isAvailable: Boolean get() = menu?.available == true || linuxAvailable || windowsAvailable

    fun install(image: Image): Boolean {
        val path = if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) {
            runCatching { parseDbusSessionUnixPath() }.getOrNull()
        } else null
        return install(image, path)
    }

    internal fun install(image: Image, path: Path?): Boolean {
        if (menu != null || linux != null || windows != null) return isAvailable
        currentImage = image
        if (path == null && isWindowsShellOs()) installWindows(image)
        if (windows == null && (path == null || System.getenv("WAYLAND_DISPLAY").isNullOrBlank())) installAwt(image)
        if (path != null && menu == null) {
            runCatching {
                lateinit var backend: LinuxTray
                backend = LinuxTray(
                    image, desktopTrayState(store?.state?.value, language),
                    activate = { action -> EventQueue.invokeLater { if (linux === backend) activate(action) } },
                    availability = { ready ->
                        EventQueue.invokeLater {
                            if (linux === backend) {
                                val wasAvailable = isAvailable
                                linuxAvailable = ready
                                if (ready) removeAwt() else installAwt(currentImage ?: image)
                                if (wasAvailable && !isAvailable) onUnavailable()
                            }
                        }
                    },
                    onScroll = { delta, orientation ->
                        EventQueue.invokeLater { if (linux === backend) scroll(delta, orientation) }
                    },
                )
                linux = backend
                backend.start(path)
            }.onFailure { installAwt(image) }
        }
        observePlayer()
        if (isAvailable) {
            activeTrayInstance = this
        }
        return isAvailable
    }

    private fun installWindows(image: Image) {
        if (windows != null) return
        runCatching {
            lateinit var backend: WindowsTray
            backend = WindowsTray(
                image,
                desktopTrayState(store?.state?.value, language),
                activate = { action -> EventQueue.invokeLater { if (windows === backend) activate(action) } },
                availability = { ready ->
                    EventQueue.invokeLater {
                        if (windows === backend) {
                            val wasAvailable = isAvailable
                            windowsAvailable = ready
                            if (ready) removeAwt() else installAwt(currentImage ?: image)
                            if (wasAvailable && !isAvailable) onUnavailable()
                        }
                    }
                },
                onScroll = { delta, orientation ->
                    EventQueue.invokeLater { if (windows === backend) scroll(delta, orientation) }
                },
            )
            if (backend.start()) {
                windows = backend
                windowsAvailable = true
            } else {
                backend.close()
            }
        }
    }

    private fun installAwt(image: Image) {
        if (menu != null) return
        runCatching {
            if (!SystemTray.isSupported()) return
            val installed = TrayMenu(image, SystemTray.getSystemTray())
            installed.update(desktopTrayState(store?.state?.value, language))
            installed.install()
            menu = installed
        }
    }

    private fun removeAwt() {
        val installed = menu ?: return
        menu = null
        installed.dispose()
    }

    fun bind(store: AppStore?, lang: String) {
        if (this.store === store && language == lang) return
        this.store = store
        language = lang
        observePlayer()
    }

    private fun observePlayer() {
        updates?.cancel()
        if (menu == null && linux == null && windows == null) return
        fun update(state: DesktopTrayState) {
            menu?.update(state)
            linux?.update(state)
            windows?.update(state)
        }
        val activeStore = store
        if (activeStore == null) {
            update(desktopTrayState(null, language))
            return
        }
        val edt = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
        updates = CoroutineScope(edt).launch {
            activeStore.state.map { desktopTrayState(it) }.distinctUntilChanged().collect(::update)
        }
    }

    fun updateIcon(image: Image) {
        val applyUpdate = {
            if (currentImage !== image) {
                currentImage = image
                menu?.updateIcon(image)
                linux?.updateIcon(image)
                windows?.updateIcon(image)
            }
        }
        if (EventQueue.isDispatchThread()) {
            applyUpdate()
        } else {
            EventQueue.invokeLater(applyUpdate)
        }
    }

    fun dispose() {
        if (activeTrayInstance === this) {
            activeTrayInstance = null
        }
        updates?.cancel()
        updates = null
        store = null
        removeAwt()
        linux?.close()
        linux = null
        linuxAvailable = false
        windows?.close()
        windows = null
        windowsAvailable = false
    }

    internal fun scroll(delta: Int, orientation: String) {
        if (delta == 0 || !orientation.equals("vertical", ignoreCase = true)) return
        val activeStore = store ?: return
        val steps = -normalizeTrayScrollSteps(delta)
        if (steps == 0) return
        val player = activeStore.state.value.player
        if (player.muted && steps < 0) return
        val base = if (player.muted) 0f else player.volume
        activeStore.setVolume((base + steps * TRAY_VOLUME_STEP).coerceIn(0f, 1f))
    }

    private fun activate(action: TrayAction) {
        when (action) {
            TrayAction.Show -> onShow()
            TrayAction.Previous -> store?.prevTrack()
            TrayAction.PlayPause -> store?.togglePlayPause()
            TrayAction.Stop -> store?.stopPlayback()
            TrayAction.Next -> store?.nextTrack()
            TrayAction.Like -> store?.let { it.state.value.player.currentTrack?.let(it::toggleLike) }
            TrayAction.Dislike -> store?.let { it.state.value.player.currentTrack?.let(it::toggleDislike) }
            TrayAction.ToggleMute -> store?.toggleMute()
            TrayAction.Exit -> onExit()
        }
    }

    private inner class TrayMenu(image: Image, private val tray: SystemTray) {
        var available = false
            private set

        private val popup = PopupMenu().apply {
            for (entry in desktopTrayState(null, language).menuEntries()) {
                val action = entry.action
                if (action == null) addSeparator() else add(MenuItem().apply {
                    addActionListener { if (menu === this@TrayMenu) activate(action) }
                })
            }
        }
        private val icon = TrayIcon(image, "YaWave", popup).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    if (menu === this@TrayMenu && event.button == MouseEvent.BUTTON1 && event.clickCount == 1) onShow()
                }
            })
        }

        // XEmbed can lose its host while the JDK retains the icon for a later panel restart.
        private val listener = PropertyChangeListener {
            EventQueue.invokeLater {
                if (menu !== this) return@invokeLater
                val wasAvailable = isAvailable
                available = SystemTray.isSupported() && icon in tray.trayIcons
                if (wasAvailable && !isAvailable) onUnavailable()
            }
        }

        fun install() {
            tray.add(icon)
            tray.addPropertyChangeListener("systemTray", listener)
            tray.addPropertyChangeListener("trayIcons", listener)
            available = SystemTray.isSupported() && icon in tray.trayIcons
        }

        fun dispose() {
            tray.removePropertyChangeListener("systemTray", listener)
            tray.removePropertyChangeListener("trayIcons", listener)
            runCatching { tray.remove(icon) }
        }

        fun update(state: DesktopTrayState) {
            icon.toolTip = state.tooltip
            state.menuEntries().forEachIndexed { index, entry ->
                if (entry.action != null) {
                    popup.getItem(index).apply {
                        label = entry.label
                        isEnabled = entry.enabled
                    }
                }
            }
        }

        fun updateIcon(image: Image) {
            icon.image = image
        }

        fun displayNotification(title: String, body: String): Boolean = runCatching {
            icon.displayMessage(title, body, TrayIcon.MessageType.INFO)
            true
        }.getOrDefault(false)
    }

    private fun showTrayNotification(title: String, body: String): Boolean {
        val currentMenu = menu ?: return false
        if (EventQueue.isDispatchThread()) {
            return currentMenu.displayNotification(title, body)
        }
        EventQueue.invokeLater {
            menu?.displayNotification(title, body)
        }
        return true
    }

    companion object {
        @Volatile
        private var activeTrayInstance: DesktopTray? = null

        fun displayNotification(title: String, body: String): Boolean =
            activeTrayInstance?.showTrayNotification(title, body) ?: false
    }
}
