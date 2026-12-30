package com.yawave.app.notifications

import com.yawave.app.desktopConfigDir
import com.yawave.app.offline.atomicWriteBytes
import com.yawave.app.ui.shell.DesktopTray
import com.yawave.app.ui.shell.LinuxNotificationsClient
import com.yawave.app.ui.state.PersistedSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class DesktopNotificationSeenStore : NotificationSeenStore {
    private val mutex = Mutex()

    private fun filePath(uid: String) =
        desktopConfigDir()
            .resolve("notifications")
            .resolve("${sanitizeNotificationUidKey(uid)}.json")

    override suspend fun load(uid: String): NotificationSeenState = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = filePath(uid).toFile()
            val raw = runCatching {
                if (file.isFile && file.canRead()) file.readText(Charsets.UTF_8) else null
            }.getOrNull()
            NotificationSeenState.decodeOrDefault(raw)
        }
    }

    override suspend fun save(uid: String, state: NotificationSeenState) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val path = filePath(uid)
                val parent = path.parent ?: return@withLock
                val bytes = NotificationSeenState.encode(state).toByteArray(Charsets.UTF_8)
                runCatching {
                    atomicWriteBytes(parent, path.fileName.toString(), bytes)
                }
            }
        }
    }

    override suspend fun clear(uid: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching { filePath(uid).toFile().delete() }
            }
        }
    }
}

actual fun createNotificationSeenStore(): NotificationSeenStore = DesktopNotificationSeenStore()

actual object PlatformLocalNotifications {
    private val linuxClientLock = Any()

    @Volatile
    private var linuxClient: LinuxNotificationsClient? = null

    private fun getLinuxClient(): LinuxNotificationsClient = synchronized(linuxClientLock) {
        linuxClient ?: LinuxNotificationsClient().also { linuxClient = it }
    }

    actual suspend fun permissionState(): NotificationPermissionState =
        NotificationPermissionState.Granted

    actual suspend fun requestPermission(): NotificationPermissionState =
        NotificationPermissionState.Granted

    actual fun openSystemSettings(): Boolean = false

    actual fun show(payload: LocalNotificationPayload): Boolean {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        return when {
            osName.contains("linux") -> showLinux(payload)
            osName.contains("mac") -> showMacOs(payload)
            else -> DesktopTray.displayNotification(payload.title, payload.body)
        }
    }

    private fun showLinux(payload: LocalNotificationPayload): Boolean {
        if (runCatching { getLinuxClient().notifyGeneral(payload.title, payload.body) }.getOrDefault(false)) {
            return true
        }
        return runCatching {
            ProcessBuilder("notify-send", "-a", "YaWave", payload.title, payload.body)
                .redirectErrorStream(true)
                .start()
            true
        }.getOrElse {
            DesktopTray.displayNotification(payload.title, payload.body)
        }
    }

    private fun showMacOs(payload: LocalNotificationPayload): Boolean {
        if (DesktopTray.displayNotification(payload.title, payload.body)) {
            return true
        }
        return runCatching {
            val escapedTitle = escapeAppleScript(payload.title)
            val escapedBody = escapeAppleScript(payload.body)
            val script = "display notification \"$escapedBody\" with title \"$escapedTitle\""
            ProcessBuilder("osascript", "-e", script)
                .redirectErrorStream(true)
                .start()
            true
        }.getOrDefault(false)
    }

    private fun escapeAppleScript(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    actual fun refreshBackgroundSchedule(settings: PersistedSettings) {
        // Desktop foreground/tray periodic polling is managed by AppStore.
    }

    actual fun cancelBackgroundSchedule() {
        // Desktop foreground/tray periodic polling is managed by AppStore.
    }
}
