package com.yawave.app.ui.shell

import com.sun.jna.Library
import com.sun.jna.Native
import com.yawave.app.ui.i18n.stringsForLang
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val DBUS_SERVICE = "org.freedesktop.DBus"
private const val DBUS_PATH = "/org/freedesktop/DBus"

private const val NOTIFICATIONS_SERVICE = "org.freedesktop.Notifications"
private const val NOTIFICATIONS_PATH = "/org/freedesktop/Notifications"
private const val NOTIFICATIONS_IFACE = "org.freedesktop.Notifications"
private const val NOTIFICATIONS_EXPIRE_TIMEOUT_MS = 4500
private const val NOTIFY_REPLY_TIMEOUT_MS = 1500L

private const val UNITY_LAUNCHER_PATH = "/com/yawave/app"
private const val UNITY_LAUNCHER_IFACE = "com.canonical.Unity.LauncherEntry"
private const val UNITY_PROGRESS_STEP = 0.02 - 1e-9

private const val SCREENSAVER_SERVICE = "org.freedesktop.ScreenSaver"
private const val SCREENSAVER_PATH = "/org/freedesktop/ScreenSaver"
private const val SCREENSAVER_IFACE = "org.freedesktop.ScreenSaver"

private const val MAX_CACHED_COVERS = 10

private const val AWT_NON_REPARENTING_ENV = "_JAVA_AWT_WM_NONREPARENTING"
private val NON_REPARENTING_SOCKET_VARS = arrayOf(
    "HYPRLAND_INSTANCE_SIGNATURE",
    "SWAYSOCK",
    "NIRI_SOCKET",
)
private val NON_REPARENTING_DESKTOP_VARS = arrayOf(
    "XDG_CURRENT_DESKTOP",
    "XDG_SESSION_DESKTOP",
    "DESKTOP_SESSION",
)
private val NON_REPARENTING_WMS = setOf(
    "hyprland",
    "sway",
    "niri",
    "river",
    "wayfire",
    "dwl",
    "dwm",
    "bspwm",
    "awesome",
    "xmonad",
    "qtile",
    "herbstluftwm",
    "leftwm",
    "spectrwm",
    "ratpoison",
    "stumpwm",
    "exwm",
)
private val DESKTOP_TOKEN_DELIMITERS = Regex("[:,\\s]+")

private interface LinuxCLib : Library {
    fun setenv(name: String, value: String, overwrite: Int): Int
}

internal fun shouldEnableLinuxNonReparentingAwt(
    osName: String = System.getProperty("os.name").orEmpty(),
    env: Map<String, String> = System.getenv(),
): Boolean {
    if (!isLinuxDesktopOs(osName)) return false
    if (env.containsKey(AWT_NON_REPARENTING_ENV)) return false
    if (NON_REPARENTING_SOCKET_VARS.any { !env[it].isNullOrBlank() }) return true
    return NON_REPARENTING_DESKTOP_VARS.any { key ->
        env[key]
            ?.split(DESKTOP_TOKEN_DELIMITERS)
            ?.any { token -> token.isNotEmpty() && token.lowercase() in NON_REPARENTING_WMS } == true
    }
}

/**
 * Sets `_JAVA_AWT_WM_NONREPARENTING=1` in the process environment before AWT/X11 initializes
 * when running under a known non-reparenting tiling WM or Wayland compositor (such as Hyprland,
 * Sway, Niri, dwm, or bspwm) and the user has not explicitly configured the variable.
 */
fun initLinuxAwtNonReparentingWorkaround() {
    if (!shouldEnableLinuxNonReparentingAwt()) return
    runCatching {
        Native.load("c", LinuxCLib::class.java).setenv(AWT_NON_REPARENTING_ENV, "1", 0)
    }
}

/**
 * Resolves the Linux desktop entry ID for notifications and launcher badges,
 * honoring Flatpak sandbox IDs when present.
 */
fun resolveLinuxDesktopEntry(env: Map<String, String> = System.getenv()): String =
    env["FLATPAK_ID"]?.trim()?.takeIf { it.isNotEmpty() } ?: "ya-wave"

/**
 * Resolves the default directory for cached Linux cover artwork files,
 * or returns `null` on non-Linux systems.
 */
fun defaultLinuxCoverCacheDir(
    osName: String = System.getProperty("os.name").orEmpty(),
    env: Map<String, String> = System.getenv(),
    userHome: String = System.getProperty("user.home").orEmpty(),
): Path? {
    if (!isLinuxDesktopOs(osName)) return null
    val baseCache = env["XDG_CACHE_HOME"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Path.of(it) }
        ?: userHome.trim().takeIf { it.isNotEmpty() }?.let { Path.of(it, ".cache") }
        ?: return null
    return baseCache.resolve("yawave").resolve("covers")
}

/**
 * Atomically caches cover art bytes on disk and returns a `file://` URI suitable
 * for MPRIS `mpris:artUrl` and Freedesktop Notifications `image-path`.
 * Old cover files beyond the 10 most recent entries are pruned.
 */
fun cacheLinuxArtworkFile(
    coverUrl: String,
    bytes: ByteArray,
    cacheDir: Path? = defaultLinuxCoverCacheDir(),
): String? {
    if (coverUrl.isBlank() || bytes.isEmpty() || cacheDir == null) return null
    return runCatching {
        Files.createDirectories(cacheDir)
        val digestHex = sha256PrefixHex(coverUrl, length = 24)
        val target = cacheDir.resolve("cover_$digestHex.img")
        val tmp = Files.createTempFile(cacheDir, "cover_$digestHex", ".tmp")
        try {
            Files.write(tmp, bytes)
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: IOException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
        pruneCoverCache(cacheDir, keepTarget = target)
        target.toUri().toString()
    }.getOrNull()
}

private fun sha256PrefixHex(input: String, length: Int): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    val full = buildString(digest.size * 2) {
        for (b in digest) {
            val v = b.toInt() and 0xFF
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0F])
        }
    }
    return full.take(length)
}

private val HEX_CHARS = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
)

private fun pruneCoverCache(cacheDir: Path, keepTarget: Path) {
    val entries = Files.list(cacheDir).use { stream ->
        stream
            .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".img") }
            .toList()
    }
    if (entries.size <= MAX_CACHED_COVERS) return
    val excess = entries.size - MAX_CACHED_COVERS
    val candidates = entries
        .filter { it != keepTarget }
        .sortedBy { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
    for (i in 0 until minOf(excess, candidates.size)) {
        runCatching { Files.deleteIfExists(candidates[i]) }
    }
}

/**
 * Pure-Kotlin `org.freedesktop.Notifications` D-Bus client supporting single-slot
 * track notification replacement and interactive `ActionInvoked` playback buttons.
 */
class LinuxNotificationsClient(
    private val socketPath: Path? = parseDbusSessionUnixPath(),
    private val desktopEntry: String = resolveLinuxDesktopEntry(),
    private val onPlayPause: () -> Unit = {},
    private val onNext: () -> Unit = {},
    private val dispatch: (() -> Unit) -> Unit = { it() },
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val lastNotificationId = AtomicInteger(0)
    private val pendingNotifyReply = AtomicReference<CompletableFuture<Int>?>(null)
    private val connectionLock = Any()
    private val notifyLock = Any()

    @Volatile
    private var connection: DbusConnection? = null

    @Volatile
    private var readerThread: Thread? = null

    fun start(): Boolean {
        if (closed.get()) return false
        synchronized(connectionLock) {
            if (connection != null) return true
            if (closed.get()) return false
            val path = socketPath ?: return false
            if (!Files.exists(path)) return false

            return runCatching {
                val ch = DbusConnection()
                try {
                    ch.connect(path)
                    val matchSerial = ch.call(DBUS_SERVICE, DBUS_PATH, DBUS_SERVICE, "AddMatch", "s") {
                        writeString("type='signal',interface='$NOTIFICATIONS_IFACE',member='ActionInvoked'")
                    }
                    ch.awaitReply(matchSerial) ?: throw IOException("D-Bus AddMatch failed")
                    connection = ch
                    readerThread = Thread({ readLoop(ch) }, "yawave-linux-notifications").apply {
                        isDaemon = true
                        start()
                    }
                    true
                } catch (t: Throwable) {
                    runCatching { ch.close() }
                    throw t
                }
            }.getOrDefault(false)
        }
    }

    fun notifyTrack(
        title: String,
        artist: String,
        album: String,
        imageFilePath: String?,
        isPlaying: Boolean,
        langCode: String = "ru",
    ) {
        if (closed.get()) return
        if (connection == null && !start()) return
        val ch = connection ?: return

        val strings = stringsForLang(langCode)
        val playPauseLabel = if (isPlaying) strings.pause else strings.play
        val nextLabel = strings.next
        val bodyText = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" — ")
        val imageHint = imageFilePath?.takeIf { it.isNotBlank() }

        synchronized(notifyLock) {
            if (closed.get()) return
            val replyFuture = CompletableFuture<Int>()
            pendingNotifyReply.set(replyFuture)
            try {
                ch.call(
                    destination = NOTIFICATIONS_SERVICE,
                    path = NOTIFICATIONS_PATH,
                    iface = NOTIFICATIONS_IFACE,
                    member = "Notify",
                    signature = "susssasa{sv}i",
                ) {
                    writeString("YaWave")
                    writeUint32(lastNotificationId.get())
                    writeString(desktopEntry)
                    writeString(title)
                    writeString(bodyText)
                    writeArray(elementAlign = 4) {
                        writeString("play-pause")
                        writeString(playPauseLabel)
                        writeString("next")
                        writeString(nextLabel)
                    }
                    writeArray(elementAlign = 8) {
                        writeDictEntry {
                            writeString("category")
                            writeVariant("s") { writeString("x-gnome.music") }
                        }
                        writeDictEntry {
                            writeString("desktop-entry")
                            writeVariant("s") { writeString(desktopEntry) }
                        }
                        writeDictEntry {
                            writeString("transient")
                            writeVariant("b") { writeBoolean(true) }
                        }
                        writeDictEntry {
                            writeString("resident")
                            writeVariant("b") { writeBoolean(false) }
                        }
                        if (imageHint != null) {
                            writeDictEntry {
                                writeString("image-path")
                                writeVariant("s") { writeString(imageHint) }
                            }
                        }
                    }
                    writeUint32(NOTIFICATIONS_EXPIRE_TIMEOUT_MS)
                }
                runCatching { replyFuture.get(NOTIFY_REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            } catch (_: Throwable) {
                // Notification daemon may be absent or shut down independently.
            } finally {
                pendingNotifyReply.compareAndSet(replyFuture, null)
            }
        }
    }

    /** Sends a general non-transient desktop notification without replacing track alerts. */
    fun notifyGeneral(title: String, body: String): Boolean {
        if (closed.get()) return false
        if (connection == null && !start()) return false
        val ch = connection ?: return false

        synchronized(notifyLock) {
            if (closed.get()) return false
            return runCatching {
                ch.call(
                    destination = NOTIFICATIONS_SERVICE,
                    path = NOTIFICATIONS_PATH,
                    iface = NOTIFICATIONS_IFACE,
                    member = "Notify",
                    signature = "susssasa{sv}i",
                ) {
                    writeString("YaWave")
                    writeUint32(0)
                    writeString(desktopEntry)
                    writeString(title)
                    writeString(body)
                    writeArray(elementAlign = 4) {}
                    writeArray(elementAlign = 8) {
                        writeDictEntry {
                            writeString("desktop-entry")
                            writeVariant("s") { writeString(desktopEntry) }
                        }
                        writeDictEntry {
                            writeString("transient")
                            writeVariant("b") { writeBoolean(false) }
                        }
                    }
                    writeUint32(6000)
                }
                true
            }.getOrDefault(false)
        }
    }

    private fun readLoop(ch: DbusConnection) {
        try {
            while (!closed.get()) {
                val msg = try {
                    ch.readMessage()
                } catch (_: Exception) {
                    break
                } ?: break

                when (msg.type) {
                    DbusMessage.TYPE_METHOD_RETURN -> {
                        if (msg.body.size >= 4) {
                            val id = runCatching {
                                DbusReader(msg.body, msg.littleEndian).readUint32()
                            }.getOrNull()
                            if (id != null && id != 0) {
                                lastNotificationId.set(id)
                                pendingNotifyReply.getAndSet(null)?.complete(id)
                            }
                        }
                    }
                    DbusMessage.TYPE_ERROR -> {
                        pendingNotifyReply.getAndSet(null)
                            ?.completeExceptionally(IOException(msg.errorName ?: "D-Bus Notify error"))
                    }
                    DbusMessage.TYPE_SIGNAL -> handleSignal(msg)
                }
            }
        } finally {
            pendingNotifyReply.getAndSet(null)?.cancel(false)
        }
    }

    private fun handleSignal(msg: DbusMessage) {
        if (msg.iface != NOTIFICATIONS_IFACE || msg.member != "ActionInvoked") return
        val parsed = runCatching {
            val reader = DbusReader(msg.body, msg.littleEndian)
            val id = reader.readUint32()
            val actionKey = reader.readString()
            id to actionKey
        }.getOrNull() ?: return

        val (id, actionKey) = parsed
        val currentId = lastNotificationId.get()
        if (currentId == 0 || id != currentId) return

        when (actionKey) {
            "play-pause" -> runCatching { dispatch(onPlayPause) }
            "next" -> runCatching { dispatch(onNext) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pendingNotifyReply.getAndSet(null)?.cancel(false)
        synchronized(connectionLock) {
            runCatching { connection?.close() }
            connection = null
            readerThread?.interrupt()
            readerThread = null
        }
    }
}

/**
 * Broadcasts `com.canonical.Unity.LauncherEntry.Update` D-Bus signals so GNOME Dash-to-Dock,
 * KDE Plasma task manager, and Ubuntu Dock show download progress on the YaWave launcher icon.
 */
class LinuxUnityLauncherClient(
    private val socketPath: Path? = parseDbusSessionUnixPath(),
    private val desktopEntry: String = resolveLinuxDesktopEntry(),
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var connection: DbusConnection? = null

    private var lastVisible: Boolean? = null
    private var lastProgress: Double? = null

    fun updateProgress(visible: Boolean, progress: Double) {
        if (closed.get()) return
        val clamped = if (progress.isNaN()) 0.0 else progress.coerceIn(0.0, 1.0)

        synchronized(lock) {
            if (closed.get()) return
            val prevVisible = lastVisible
            val prevProgress = lastProgress
            if (prevVisible != null) {
                if (!visible && !prevVisible) return
                if (visible == prevVisible && prevProgress != null) {
                    val isBoundaryJump = (clamped == 0.0 && prevProgress > 0.0) || (clamped == 1.0 && prevProgress < 1.0)
                    if (!isBoundaryJump && abs(clamped - prevProgress) < UNITY_PROGRESS_STEP) {
                        return
                    }
                }
            }

            val ch = ensureConnectedLocked() ?: return
            val sent = runCatching {
                ch.signal(
                    path = UNITY_LAUNCHER_PATH,
                    iface = UNITY_LAUNCHER_IFACE,
                    member = "Update",
                    signature = "sa{sv}",
                ) {
                    writeString("application://$desktopEntry.desktop")
                    writeArray(elementAlign = 8) {
                        writeDictEntry {
                            writeString("progress")
                            writeVariant("d") { writeDouble(clamped) }
                        }
                        writeDictEntry {
                            writeString("progress-visible")
                            writeVariant("b") { writeBoolean(visible) }
                        }
                    }
                }
                true
            }.getOrElse {
                runCatching { ch.close() }
                connection = null
                false
            }
            if (sent) {
                lastVisible = visible
                lastProgress = clamped
            }
        }
    }

    private fun ensureConnectedLocked(): DbusConnection? {
        connection?.let { return it }
        val path = socketPath ?: return null
        if (!Files.exists(path)) return null
        return runCatching {
            DbusConnection().also {
                it.connect(path)
                connection = it
            }
        }.getOrNull()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            runCatching { connection?.close() }
            connection = null
        }
    }
}

/**
 * Inhibits desktop idle/suspend via `org.freedesktop.ScreenSaver` while offline
 * downloads are active, releasing the cookie cleanly on completion or close.
 */
class LinuxSuspendInhibitor(
    private val socketPath: Path? = parseDbusSessionUnixPath(),
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private var connection: DbusConnection? = null
    private var activeCookie: Int? = null

    fun setInhibited(active: Boolean, reason: String = "Downloading offline tracks") {
        synchronized(lock) {
            if (closed.get()) return
            if (active) {
                if (activeCookie != null) return
                val ch = ensureConnectedLocked() ?: return
                val cookie = runCatching {
                    val serial = ch.call(
                        destination = SCREENSAVER_SERVICE,
                        path = SCREENSAVER_PATH,
                        iface = SCREENSAVER_IFACE,
                        member = "Inhibit",
                        signature = "ss",
                    ) {
                        writeString("YaWave")
                        writeString(reason)
                    }
                    val reply = ch.awaitReply(serial)
                    if (reply != null && reply.type == DbusMessage.TYPE_METHOD_RETURN && reply.body.size >= 4) {
                        DbusReader(reply.body, reply.littleEndian).readUint32()
                    } else {
                        null
                    }
                }.getOrElse {
                    resetConnectionLocked()
                    null
                }
                if (cookie != null) {
                    activeCookie = cookie
                }
            } else {
                releaseCookieLocked()
            }
        }
    }

    private fun releaseCookieLocked() {
        val cookie = activeCookie ?: return
        activeCookie = null
        val ch = connection ?: return
        runCatching {
            val serial = ch.call(
                destination = SCREENSAVER_SERVICE,
                path = SCREENSAVER_PATH,
                iface = SCREENSAVER_IFACE,
                member = "UnInhibit",
                signature = "u",
            ) {
                writeUint32(cookie)
            }
            ch.awaitReply(serial)
        }.onFailure {
            resetConnectionLocked()
        }
    }

    private fun ensureConnectedLocked(): DbusConnection? {
        connection?.let { return it }
        val path = socketPath ?: return null
        if (!Files.exists(path)) return null
        return runCatching {
            DbusConnection().also {
                it.connect(path)
                connection = it
            }
        }.getOrNull()
    }

    private fun resetConnectionLocked() {
        runCatching { connection?.close() }
        connection = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            releaseCookieLocked()
            resetConnectionLocked()
        }
    }
}
