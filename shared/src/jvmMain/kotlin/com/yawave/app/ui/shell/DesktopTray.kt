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
import java.util.concurrent.Executor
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
        exit = if (english) "Exit" else "Выйти",
        canPlay = state != null,
        canStop = metadata != null || (state?.wave?.loading == true && state.wave.activeStation.isNotBlank()),
        hasTrack = metadata != null,
        canGoNext = metadata?.canGoNext == true,
    )
}

/** Owned by the desktop application on the AWT event thread, independently of window visibility. */
class DesktopTray(private val onShow: () -> Unit, private val onExit: () -> Unit) {
    private var store: AppStore? = null
    private var language = "ru"
    private var menu: TrayMenu? = null
    private var updates: Job? = null

    fun install(image: Image): Boolean {
        if (menu != null) return true
        return runCatching {
            if (!SystemTray.isSupported()) return false
            val tray = SystemTray.getSystemTray()
            val installed = TrayMenu(image)
            installed.update(desktopTrayState(store?.state?.value, language))
            tray.add(installed.icon)
            menu = installed
            observePlayer()
            true
        }.getOrElse {
            dispose()
            false
        }
    }

    fun bind(store: AppStore?, lang: String) {
        if (this.store === store && language == lang) return
        this.store = store
        language = lang
        observePlayer()
    }

    private fun observePlayer() {
        updates?.cancel()
        val activeMenu = menu ?: return
        val activeStore = store
        if (activeStore == null) {
            activeMenu.update(desktopTrayState(null, language))
            return
        }
        val edt = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
        updates = CoroutineScope(edt).launch {
            activeStore.state.map { desktopTrayState(it) }.distinctUntilChanged().collect(activeMenu::update)
        }
    }

    fun dispose() {
        updates?.cancel()
        updates = null
        store = null
        menu?.let { runCatching { SystemTray.getSystemTray().remove(it.icon) } }
        menu = null
    }

    private inner class TrayMenu(image: Image) {
        private val popup = PopupMenu()
        private fun item(action: () -> Unit) = MenuItem().apply {
            addActionListener { action() }
            popup.add(this)
        }

        private val show = item(onShow)
        init { popup.addSeparator() }
        private val previous = item { store?.prevTrack() }
        private val playPause = item { store?.togglePlayPause() }
        private val stop = item { store?.stopPlayback() }
        private val next = item { store?.nextTrack() }
        init { popup.addSeparator() }
        private val like = item { store?.let { it.state.value.player.currentTrack?.let(it::toggleLike) } }
        private val dislike = item { store?.let { it.state.value.player.currentTrack?.let(it::toggleDislike) } }
        init { popup.addSeparator() }
        private val exit = item(onExit)
        val icon = TrayIcon(image, "YaWave", popup).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) onShow()
                }
            })
        }

        fun update(state: DesktopTrayState) {
            icon.toolTip = state.tooltip
            show.label = state.show
            previous.label = state.previous
            previous.isEnabled = state.hasTrack
            playPause.label = state.playPause
            playPause.isEnabled = state.canPlay
            stop.label = state.stop
            stop.isEnabled = state.canStop
            next.label = state.next
            next.isEnabled = state.canGoNext
            like.label = state.like
            like.isEnabled = state.hasTrack
            dislike.label = state.dislike
            dislike.isEnabled = state.hasTrack
            exit.label = state.exit
        }
    }
}
