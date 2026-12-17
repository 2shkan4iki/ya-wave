package com.yawave.app.ui.shell

import java.awt.Image
import java.io.IOException
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val BUS = "org.freedesktop.DBus"
private const val BUS_PATH = "/org/freedesktop/DBus"
private const val WATCHER = "org.kde.StatusNotifierWatcher"
private const val WATCHER_PATH = "/StatusNotifierWatcher"

/** Registration is asynchronous. A lost owner invalidates replies still in flight from the old panel. */
internal class LinuxTrayWatcher(
    private val queryHost: () -> Int,
    private val register: () -> Int,
    private val availability: (Boolean) -> Unit,
) {
    private var hostQuery: Int? = null
    private var registration: Int? = null
    private var registered = false

    fun checkHost() {
        hostQuery = queryHost()
    }

    private fun unavailable() {
        hostQuery = null
        registration = null
        registered = false
        availability(false)
    }

    fun receive(message: DbusMessage) {
        if (message.type == DbusMessage.TYPE_SIGNAL) {
            when {
                message.sender == BUS && message.iface == BUS && message.member == "NameOwnerChanged" -> {
                    val input = DbusReader(message.body, message.littleEndian)
                    if (input.readString() != WATCHER) return
                    input.readString() // old owner
                    unavailable()
                    if (input.readString().isNotEmpty()) checkHost()
                }
                message.path == WATCHER_PATH && message.iface == WATCHER -> when (message.member) {
                    "StatusNotifierHostRegistered" -> checkHost()
                    "StatusNotifierHostUnregistered" -> {
                        unavailable()
                        checkHost()
                    }
                }
            }
            return
        }
        val reply = message.replySerial ?: return
        val success = message.type == DbusMessage.TYPE_METHOD_RETURN
        when (reply) {
            hostQuery -> {
                hostQuery = null
                val input = DbusReader(message.body, message.littleEndian)
                if (success && message.signature == "v" && input.readSignature() == "b" && input.readUint32() != 0) {
                    if (!registered && registration == null) registration = register()
                } else unavailable()
            }
            registration -> {
                registration = null
                registered = success
                availability(success)
            }
        }
    }
}

/** Separate from MPRIS so the tray also works before sign-in and survives logout. */
internal class LinuxTray(
    image: Image,
    initial: DesktopTrayState,
    activate: (TrayAction) -> Unit,
    private val availability: (Boolean) -> Unit,
    onScroll: (Int, String) -> Unit = { _, _ -> },
) : AutoCloseable {
    private data class Snapshot(val state: DesktopTrayState, val revision: Int, val iconRevision: Int = 0)

    private val item = LinuxStatusNotifierItem(image, activate, onScroll)
    private val snapshot = MutableStateFlow(Snapshot(initial, 1))
    private var lastLayoutRevision = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bus = DbusConnection()
    private val watcher = LinuxTrayWatcher(
        queryHost = {
            bus.call(WATCHER, WATCHER_PATH, PROPERTIES_IFACE, "Get", "ss") {
                writeString(WATCHER)
                writeString("IsStatusNotifierHostRegistered")
            }
        },
        register = {
            // The watcher pairs this object path with our unique sender name, even for multiple instances.
            bus.call(WATCHER, WATCHER_PATH, WATCHER, "RegisterStatusNotifierItem", "s") { writeString(ITEM_PATH) }
        },
        availability = availability,
    )

    fun start(path: Path) {
        scope.launch {
            try {
                bus.connect(path)
                match("sender='$BUS',interface='$BUS',member='NameOwnerChanged',arg0='$WATCHER'")
                match("sender='$WATCHER',interface='$WATCHER',path='$WATCHER_PATH'")
                watcher.checkHost()
                // Observe changes before the first request can read the menu snapshot.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        publishUpdates()
                    } catch (_: IOException) {
                        // A failed write need not wake the blocking read on its own.
                        bus.close()
                    }
                }
                while (isActive) {
                    val message = bus.readMessage() ?: break
                    if (message.type == DbusMessage.TYPE_METHOD_CALL) handleCall(message) else watcher.receive(message)
                }
            } catch (_: Exception) {
                // A session bus may be unavailable or shut down before the application.
            } finally {
                availability(false)
                close()
            }
        }
    }

    private fun match(rule: String) {
        bus.call(BUS, BUS_PATH, BUS, "AddMatch", "s") { writeString("type='signal',$rule") }
    }

    fun update(state: DesktopTrayState) {
        snapshot.update { previous ->
            if (state != previous.state) previous.copy(state = state, revision = previous.revision + 1) else previous
        }
    }

    fun updateIcon(image: Image) {
        item.updateIcon(image)
        snapshot.update { previous -> previous.copy(iconRevision = previous.iconRevision + 1) }
    }

    private suspend fun publishUpdates() {
        var previous = snapshot.value
        snapshot.collect { current ->
            if (previous != current) {
                if (current.state != previous.state) {
                    val propWriter = DbusWriter()
                    if (LinuxTrayMenu.writePropertiesUpdated(propWriter, previous.state, current.state)) {
                        bus.signal(MENU_PATH, MENU_IFACE, "ItemsPropertiesUpdated", "a(ia{sv})a(ias)") {
                            writeRaw(propWriter.toByteArray())
                        }
                    }
                    bus.signal(MENU_PATH, MENU_IFACE, "LayoutUpdated", "ui") {
                        writeUint32(current.revision)
                        writeUint32(0)
                    }
                    if (current.state.tooltip != previous.state.tooltip) bus.signal(ITEM_PATH, ITEM_IFACE, "NewToolTip")
                }
                if (current.iconRevision != previous.iconRevision) {
                    bus.signal(ITEM_PATH, ITEM_IFACE, "NewIcon")
                }
                previous = current
            }
        }
    }

    private fun handleCall(call: DbusMessage) {
        val expectsReply = call.flags and DbusMessage.FLAG_NO_REPLY_EXPECTED == 0
        val current = snapshot.value
        val reply = try {
            item.handle(call, current.state, current.revision, needUpdate = current.revision != lastLayoutRevision)
        } catch (_: Exception) {
            if (expectsReply) bus.sendError(call, "$BUS.Error.InvalidArgs", "Invalid arguments")
            return
        }
        if (reply != null && call.path == MENU_PATH && call.iface == MENU_IFACE && call.member == "GetLayout") {
            lastLayoutRevision = current.revision
        }
        if (!expectsReply) return
        when {
            reply != null -> bus.sendReturn(call, reply.signature, reply.body)
            call.iface == PROPERTIES_IFACE -> bus.sendError(call, "$BUS.Error.UnknownProperty", "Unknown tray property")
            else -> bus.sendError(call, "$BUS.Error.UnknownMethod", "Unknown tray method")
        }
    }

    override fun close() {
        scope.cancel()
        bus.close()
    }
}
