package com.yawave.app.ui.shell

import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxStatusNotifierTest {
    private val actions = mutableListOf<TrayAction>()
    private val item = LinuxStatusNotifierItem(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, 0xff123456.toInt())
    }, actions::add)
    private val initial = desktopTrayState(null)

    private fun get(property: String, menu: Boolean = false): DbusReader {
        val call = DbusMessage(
            DbusMessage.TYPE_METHOD_CALL, 0, 1,
            path = if (menu) "/Menu" else "/StatusNotifierItem",
            iface = "org.freedesktop.DBus.Properties", member = "Get", signature = "ss",
            body = DbusWriter().apply {
                writeString(if (menu) "com.canonical.dbusmenu" else "org.kde.StatusNotifierItem")
                writeString(property)
            }.toByteArray(),
        )
        val reply = requireNotNull(item.handle(call, initial, 1))
        assertEquals("v", reply.signature)
        return DbusReader(reply.body, true)
    }

    @Test
    fun advertisesAnActiveClickableItemAndMenuEvenBeforeLogin() {
        assertEquals("Active", get("Status").run { readSignature(); readString() })
        assertEquals("yawave", get("Id").run { readSignature(); readString() })
        assertEquals(0, get("ItemIsMenu").run { readSignature(); readUint32() })
        get("Menu").apply {
            assertEquals("o", readSignature())
            assertEquals("/Menu", readString())
        }
        assertEquals(3, get("Version", menu = true).run { readSignature(); readUint32() })
    }

    @Test
    fun pixmapIsSentAsNetworkOrderArgbWithoutAnInstalledIconTheme() {
        get("IconPixmap").apply {
            assertEquals("a(iiay)", readSignature())
            assertTrue(readUint32() > 0)
            align(8)
            val width = readUint32()
            assertTrue(width in 16..128)
            assertEquals(width, readUint32())
            assertEquals(width * width * 4, readUint32())
            assertEquals(listOf(255, 18, 52, 86), List(4) { readByte() })
        }
    }

    @Test
    fun activationOnlyWorksOnTheNotifierObject() {
        val call = DbusMessage(DbusMessage.TYPE_METHOD_CALL, 0, 1, "/StatusNotifierItem",
            "org.kde.StatusNotifierItem", "Activate", signature = "ii", body = ByteArray(8))
        assertNull(item.handle(call.copy(path = "/Menu"), initial, 1))
        assertTrue(actions.isEmpty())
        assertEquals("", item.handle(call, initial, 1)?.signature)
        assertEquals(listOf(TrayAction.Show), actions)
    }

    @Test
    fun hostLossInvalidatesPendingRegistrationEvenWhenWatcherStaysAlive() {
        var serial = 0
        val availability = mutableListOf<Boolean>()
        val watcher = LinuxTrayWatcher({ ++serial }, { ++serial }, availability::add)
        val host = DbusMessage(DbusMessage.TYPE_METHOD_RETURN, 0, 1, replySerial = 1, signature = "v",
            body = DbusWriter().apply { writeVariant("b") { writeBoolean(true) } }.toByteArray())
        val registration = DbusMessage(DbusMessage.TYPE_METHOD_RETURN, 0, 2, replySerial = 2)
        val lost = DbusMessage(DbusMessage.TYPE_SIGNAL, 0, 3, "/StatusNotifierWatcher",
            "org.kde.StatusNotifierWatcher", "StatusNotifierHostUnregistered")
        watcher.checkHost()
        watcher.receive(host)
        watcher.receive(lost)
        watcher.receive(registration)
        assertEquals(listOf(false), availability)
        watcher.receive(host.copy(replySerial = 3))
        watcher.receive(registration.copy(replySerial = 4))
        assertTrue(availability.last())
        watcher.receive(lost)
        assertFalse(availability.last())
    }

    @Test
    fun staleRepliesCannotEnableBackgroundAfterPanelDisappears() {
        var serial = 0
        val availability = mutableListOf<Boolean>()
        val watcher = LinuxTrayWatcher({ ++serial }, { ++serial }, availability::add)
        watcher.checkHost()
        fun reply(id: Int, host: Boolean) = DbusMessage(DbusMessage.TYPE_METHOD_RETURN, 0, 1, replySerial = id,
            body = DbusWriter().apply { writeVariant("b") { writeBoolean(host) } }.toByteArray(), signature = "v")
        watcher.receive(reply(1, true))
        assertEquals(2, serial)
        assertFalse(true in availability)
        val lost = DbusMessage(DbusMessage.TYPE_SIGNAL, 0, 5, "/org/freedesktop/DBus", "org.freedesktop.DBus",
            "NameOwnerChanged", sender = "org.freedesktop.DBus", signature = "sss", body = DbusWriter().apply {
                writeString("org.kde.StatusNotifierWatcher"); writeString(":1.20"); writeString("")
            }.toByteArray())
        watcher.receive(lost)
        watcher.receive(DbusMessage(DbusMessage.TYPE_METHOD_RETURN, 0, 2, replySerial = 2))
        assertFalse(true in availability)
        watcher.receive(lost.copy(body = DbusWriter().apply {
            writeString("org.kde.StatusNotifierWatcher"); writeString(""); writeString(":1.21")
        }.toByteArray()))
        watcher.receive(reply(3, true))
        watcher.receive(DbusMessage(DbusMessage.TYPE_METHOD_RETURN, 0, 3, replySerial = 4))
        assertTrue(availability.last())
        watcher.receive(lost)
        assertFalse(availability.last())
    }
}
