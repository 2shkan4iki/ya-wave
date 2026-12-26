package com.yawave.app.ui.shell

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.GraphicsEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val QUNS_BUSY = 2
internal const val QUNS_RUNNING_D3D_FULL_SCREEN = 3

private const val GAMEMODE_DBUS_DEST = "com.feralinteractive.GameMode"
private const val GAMEMODE_DBUS_PATH = "/com/feralinteractive/GameMode"
private const val GAMEMODE_DBUS_IFACE = "com.feralinteractive.GameMode"
private const val DBUS_PROPERTIES_IFACE = "org.freedesktop.DBus.Properties"

private const val ERROR_SUCCESS = 0
private const val RRF_RT_REG_DWORD = 0x00000010
// Win32 HKEY_CURRENT_USER is ((HKEY)(ULONG_PTR)((LONG)0x80000001)), which sign-extends on Win64.
private const val HKEY_CURRENT_USER_VAL: Int = 0x80000001.toInt()
private const val GAME_BAR_REG_KEY = "Software\\Microsoft\\GameBar"
private const val AUTO_GAME_MODE_REG_VALUE = "AutoGameModeEnabled"

private val NON_GAME_FULLSCREEN_PROCESS_NAMES = setOf(
    "chrome.exe",
    "msedge.exe",
    "firefox.exe",
    "opera.exe",
    "brave.exe",
    "vivaldi.exe",
    "yandex.exe",
    "browser.exe",
    "vlc.exe",
    "mpv.exe",
    "mpc-hc.exe",
    "mpc-hc64.exe",
    "mpc-be.exe",
    "mpc-be64.exe",
    "potplayermini.exe",
    "potplayermini64.exe",
    "wmplayer.exe",
    "video.ui.exe",
    "zoom.exe",
    "teams.exe",
    "ms-teams.exe",
    "discord.exe",
    "telegram.exe",
    "code.exe",
    "idea64.exe",
    "rider64.exe",
    "studio64.exe",
    "devenv.exe",
    "windowsterminal.exe",
    "wt.exe",
    "powershell.exe",
    "pwsh.exe",
    "cmd.exe",
    "powerpnt.exe",
    "mstsc.exe",
    "moonlight.exe",
    "parsec.exe",
    "obs64.exe",
    "obs32.exe",
    "photos.exe",
    "photosapp.exe",
    "explorer.exe",
    "applicationframehost.exe",
    "shellexperiencehost.exe",
    "searchhost.exe",
    "lockapp.exe",
    "spotify.exe",
    "slack.exe",
    "notion.exe",
    "figma.exe",
    "yawave.exe",
)

/**
 * Parses a D-Bus `org.freedesktop.DBus.Properties.Get("com.feralinteractive.GameMode", "ClientCount")`
 * reply containing a variant (`v`) with an `int32` (`i`) or `uint32` (`u`) client count.
 */
internal fun parseGameModeClientCountReply(message: DbusMessage): Int? {
    if (message.type != DbusMessage.TYPE_METHOD_RETURN) return null
    if (message.signature != "v" || message.body.isEmpty()) return null
    return runCatching {
        val reader = DbusReader(message.body, message.littleEndian)
        when (reader.readSignature()) {
            "i", "u" -> reader.readUint32()
            else -> null
        }
    }.getOrNull()
}

internal fun isForegroundProcessLikelyGame(
    processCommand: String?,
    foregroundPid: Long,
    currentPid: Long,
): Boolean {
    if (foregroundPid <= 0L || foregroundPid == currentPid) return false
    if (processCommand.isNullOrBlank()) return false
    val exeName = processCommand
        .substringAfterLast('\\')
        .substringAfterLast('/')
        .trim()
        .lowercase()
    if (exeName.isEmpty()) return false
    return exeName !in NON_GAME_FULLSCREEN_PROCESS_NAMES
}

/**
 * Classifies whether Windows Game Mode should be treated as active for auto Light Mode.
 * Respects the user's Windows Game Mode setting (`AutoGameModeEnabled`).
 */
internal fun isWindowsGameModeActive(
    qunsState: Int,
    windowsGameModeSettingEnabled: Boolean,
    isForegroundFullScreenGameWindow: Boolean = false,
): Boolean {
    if (!windowsGameModeSettingEnabled) return false
    if (qunsState == QUNS_RUNNING_D3D_FULL_SCREEN) return true
    if (qunsState == QUNS_BUSY && isForegroundFullScreenGameWindow) return true
    return false
}

private interface GameModeShell32 : StdCallLibrary {
    fun SHQueryUserNotificationState(pquns: IntByReference): Int
}

private interface GameModeAdvapi32 : StdCallLibrary {
    fun RegGetValueW(
        hkey: Pointer,
        lpSubKey: WString,
        lpValue: WString,
        dwFlags: Int,
        pdwType: IntByReference?,
        pvData: Memory?,
        pcbData: IntByReference,
    ): Int
}

private interface GameModeUser32 : StdCallLibrary {
    fun GetForegroundWindow(): Pointer?
    fun GetWindowThreadProcessId(hWnd: Pointer, lpdwProcessId: IntByReference): Int
}

/**
 * Periodically checks desktop Game Mode state (Linux `gamemoded` over session D-Bus or
 * Windows Game Mode via JNA `shell32` + `advapi32` + `user32`) without spawning external processes.
 */
internal class DesktopGameModeMonitor(
    private val onGameModeChanged: (Boolean) -> Unit,
    private val pollIntervalMs: Long = 3_000L,
) : AutoCloseable {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var linuxDbus: DbusConnection? = null
    private var enabled = false
    private var lastReported = false
    private var closed = false

    private val shell32 by lazy { runCatching { Native.load("shell32", GameModeShell32::class.java) }.getOrNull() }
    private val advapi32 by lazy { runCatching { Native.load("advapi32", GameModeAdvapi32::class.java) }.getOrNull() }
    private val user32 by lazy { runCatching { Native.load("user32", GameModeUser32::class.java) }.getOrNull() }
    private val winProbeLock = Any()
    private val qunsStateRef by lazy { IntByReference(0) }
    private val regDwordBuffer by lazy { Memory(4L) }
    private val regDwordSizeRef by lazy { IntByReference(4) }

    fun setEnabled(enable: Boolean) {
        val shouldNotifyFalse: Boolean
        synchronized(lock) {
            if (closed) return
            if (enabled == enable) return
            enabled = enable
            if (!enable) {
                pollJob?.cancel()
                pollJob = null
                closeLinuxDbusLocked()
                shouldNotifyFalse = lastReported
                lastReported = false
            } else {
                shouldNotifyFalse = false
                pollJob = scope.launch { pollLoop() }
            }
        }
        if (shouldNotifyFalse) {
            onGameModeChanged(false)
        }
    }

    override fun close() {
        val shouldNotifyFalse: Boolean
        synchronized(lock) {
            if (closed) return
            closed = true
            enabled = false
            pollJob?.cancel()
            pollJob = null
            closeLinuxDbusLocked()
            shouldNotifyFalse = lastReported
            lastReported = false
        }
        scope.cancel()
        if (shouldNotifyFalse) {
            onGameModeChanged(false)
        }
    }

    private suspend fun pollLoop() {
        val isWindows = isWindowsShellOs()
        val isLinux = isLinuxDesktopOs() && !GraphicsEnvironment.isHeadless()
        if (!isWindows && !isLinux) return

        while (scope.isActive) {
            val active = when {
                isWindows -> probeWindowsGameMode()
                isLinux -> probeLinuxGameMode()
                else -> false
            }
            val changed = synchronized(lock) {
                if (!enabled || closed || lastReported == active) {
                    false
                } else {
                    lastReported = active
                    true
                }
            }
            if (changed) {
                onGameModeChanged(active)
            }
            delay(pollIntervalMs)
        }
    }

    private fun probeLinuxGameMode(): Boolean {
        val conn = getOrConnectLinuxDbus() ?: return false
        return try {
            val serial = conn.call(
                destination = GAMEMODE_DBUS_DEST,
                path = GAMEMODE_DBUS_PATH,
                iface = DBUS_PROPERTIES_IFACE,
                member = "Get",
                signature = "ss",
                flags = DbusMessage.FLAG_NO_AUTO_START,
            ) {
                writeString(GAMEMODE_DBUS_IFACE)
                writeString("ClientCount")
            }
            val reply = conn.awaitReply(serial)
            if (reply == null) {
                synchronized(lock) { closeLinuxDbusLocked() }
                false
            } else {
                (parseGameModeClientCountReply(reply) ?: 0) > 0
            }
        } catch (_: Throwable) {
            synchronized(lock) { closeLinuxDbusLocked() }
            false
        }
    }

    private fun getOrConnectLinuxDbus(): DbusConnection? {
        synchronized(lock) {
            if (!enabled || closed) return null
            linuxDbus?.let { return it }
        }
        val busPath = parseDbusSessionUnixPath() ?: return null
        val created = runCatching {
            val conn = DbusConnection()
            try {
                conn.connect(busPath)
                conn
            } catch (t: Throwable) {
                runCatching { conn.close() }
                throw t
            }
        }.getOrNull() ?: return null

        synchronized(lock) {
            if (!enabled || closed) {
                runCatching { created.close() }
                return null
            }
            linuxDbus = created
            return created
        }
    }

    private fun closeLinuxDbusLocked() {
        runCatching { linuxDbus?.close() }
        linuxDbus = null
    }

    private fun probeWindowsGameMode(): Boolean {
        val s32 = shell32 ?: return false
        val hr: Int
        val quns: Int
        synchronized(winProbeLock) {
            qunsStateRef.value = 0
            hr = runCatching { s32.SHQueryUserNotificationState(qunsStateRef) }.getOrDefault(-1)
            quns = qunsStateRef.value
        }
        if (hr != 0) return false
        if (quns != QUNS_BUSY && quns != QUNS_RUNNING_D3D_FULL_SCREEN) return false
        val settingEnabled = isWindowsAutoGameModeSettingEnabled()
        val isGameWindow = if (quns == QUNS_BUSY && settingEnabled) {
            isForegroundWindowLikelyGame()
        } else {
            false
        }
        return isWindowsGameModeActive(
            qunsState = quns,
            windowsGameModeSettingEnabled = settingEnabled,
            isForegroundFullScreenGameWindow = isGameWindow,
        )
    }

    private fun isWindowsAutoGameModeSettingEnabled(): Boolean {
        val adv = advapi32 ?: return true
        val res: Int
        val value: Int
        synchronized(winProbeLock) {
            regDwordBuffer.setInt(0L, 0)
            regDwordSizeRef.value = 4
            res = runCatching {
                adv.RegGetValueW(
                    hkey = Pointer.createConstant(HKEY_CURRENT_USER_VAL),
                    lpSubKey = WString(GAME_BAR_REG_KEY),
                    lpValue = WString(AUTO_GAME_MODE_REG_VALUE),
                    dwFlags = RRF_RT_REG_DWORD,
                    pdwType = null,
                    pvData = regDwordBuffer,
                    pcbData = regDwordSizeRef,
                )
            }.getOrDefault(-1)
            value = if (res == ERROR_SUCCESS) regDwordBuffer.getInt(0L) else 1
        }
        return if (res == ERROR_SUCCESS) {
            value != 0
        } else {
            // Windows 10/11 defaults Game Mode to enabled when the value is absent.
            true
        }
    }

    private fun isForegroundWindowLikelyGame(): Boolean {
        val u32 = user32 ?: return false
        val hwnd = runCatching { u32.GetForegroundWindow() }.getOrNull() ?: return false
        val pidRef = IntByReference(0)
        runCatching { u32.GetWindowThreadProcessId(hwnd, pidRef) }
        val pid = pidRef.value.toLong() and 0xFFFFFFFFL
        if (pid <= 0L) return false
        val currentPid = runCatching { ProcessHandle.current().pid() }.getOrDefault(-1L)
        val command = runCatching {
            ProcessHandle.of(pid).orElse(null)?.info()?.command()?.orElse(null)
        }.getOrNull()
        return isForegroundProcessLikelyGame(
            processCommand = command,
            foregroundPid = pid,
            currentPid = currentPid,
        )
    }
}
