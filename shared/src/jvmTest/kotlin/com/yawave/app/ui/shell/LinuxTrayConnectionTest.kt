package com.yawave.app.ui.shell

import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinuxTrayConnectionTest {
    @Test(timeout = 15000)
    fun failedMenuWriteReleasesBlockedReaderAndRevokesAvailability() {
        if (!System.getProperty("os.name").startsWith("Linux")) return
        val dir = Files.createTempDirectory("sni")
        val path = dir.resolve("bus")
        val availability = LinkedBlockingQueue<Boolean>()
        val initial = desktopTrayState(null)
        val icon = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
        try {
            ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
                server.bind(UnixDomainSocketAddress.of(path))
                LinuxTray(icon, initial, {}, availability::add).use { tray ->
                    tray.start(path)
                    server.accept().use { peer ->
                        val input = DataInputStream(Channels.newInputStream(peer))
                        val output = Channels.newOutputStream(peer)
                        fun readLine() {
                            while (input.readUnsignedByte() != '\n'.code) {}
                        }
                        fun readCall(expected: String): Int {
                            val header = ByteArray(16).also(input::readFully)
                            val lengths = DbusReader(header, true, initialPos = 4)
                            val bodySize = lengths.readUint32()
                            val serial = lengths.readUint32()
                            val fieldsSize = lengths.readUint32()
                            val rest = ByteArray(((fieldsSize + 7) and -8) + bodySize).also(input::readFully)
                            assertEquals(expected, DbusMessage.decode(header + rest).member)
                            return serial
                        }
                        fun reply(serial: Int, signature: String? = null, body: ByteArray = byteArrayOf()) {
                            output.write(DbusMessage.encode(DbusMessage.TYPE_METHOD_RETURN, serial,
                                replySerial = serial, signature = signature, body = body))
                        }
                        readLine() // AUTH EXTERNAL
                        output.write("OK 0123456789abcdef0123456789abcdef\r\n".toByteArray())
                        readLine() // BEGIN
                        reply(readCall("Hello"), "s", DbusWriter().apply { writeString(":1.1") }.toByteArray())
                        repeat(2) { reply(readCall("AddMatch")) }
                        reply(readCall("Get"), "v", DbusWriter().apply {
                            writeVariant("b") { writeBoolean(true) }
                        }.toByteArray())
                        reply(readCall("RegisterStatusNotifierItem"))
                        assertEquals(true, availability.poll(3, TimeUnit.SECONDS))
                        // Only the writer sees the failure. The reader has no EOF to wake it up.
                        peer.shutdownInput()
                        tray.update(initial.copy(tooltip = "YaWave · Track"))
                        assertEquals(false, availability.poll(3, TimeUnit.SECONDS))
                    }
                }
            }
        } finally {
            Files.deleteIfExists(path)
            Files.delete(dir)
        }
    }

    @Test(timeout = 15000)
    fun scrollMethodCallIsDispatchedAndRepliedOverDbus() {
        if (!System.getProperty("os.name").startsWith("Linux")) return
        val dir = Files.createTempDirectory("sni-scroll")
        val path = dir.resolve("bus")
        val availability = LinkedBlockingQueue<Boolean>()
        val scrolls = LinkedBlockingQueue<Pair<Int, String>>()
        val initial = desktopTrayState(null)
        val icon = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
        try {
            ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
                server.bind(UnixDomainSocketAddress.of(path))
                LinuxTray(icon, initial, {}, availability::add, { delta, orientation ->
                    scrolls.add(delta to orientation)
                }).use { tray ->
                    tray.start(path)
                    server.accept().use { peer ->
                        val input = DataInputStream(Channels.newInputStream(peer))
                        val output = Channels.newOutputStream(peer)
                        fun readLine() {
                            while (input.readUnsignedByte() != '\n'.code) {}
                        }
                        fun readMessage(): DbusMessage {
                            val header = ByteArray(16).also(input::readFully)
                            val lengths = DbusReader(header, true, initialPos = 4)
                            val bodySize = lengths.readUint32()
                            lengths.readUint32() // serial
                            val fieldsSize = lengths.readUint32()
                            val rest = ByteArray(((fieldsSize + 7) and -8) + bodySize).also(input::readFully)
                            return DbusMessage.decode(header + rest)
                        }
                        fun readCall(expected: String): Int {
                            val msg = readMessage()
                            assertEquals(expected, msg.member)
                            return msg.serial
                        }
                        fun reply(serial: Int, signature: String? = null, body: ByteArray = byteArrayOf()) {
                            output.write(DbusMessage.encode(DbusMessage.TYPE_METHOD_RETURN, serial,
                                replySerial = serial, signature = signature, body = body))
                        }
                        readLine() // AUTH EXTERNAL
                        output.write("OK 0123456789abcdef0123456789abcdef\r\n".toByteArray())
                        readLine() // BEGIN
                        reply(readCall("Hello"), "s", DbusWriter().apply { writeString(":1.1") }.toByteArray())
                        repeat(2) { reply(readCall("AddMatch")) }
                        reply(readCall("Get"), "v", DbusWriter().apply {
                            writeVariant("b") { writeBoolean(true) }
                        }.toByteArray())
                        reply(readCall("RegisterStatusNotifierItem"))
                        assertEquals(true, availability.poll(3, TimeUnit.SECONDS))

                        val scrollBody = DbusWriter().apply {
                            writeUint32(-120)
                            writeString("vertical")
                        }.toByteArray()
                        output.write(
                            DbusMessage.encode(
                                type = DbusMessage.TYPE_METHOD_CALL,
                                serial = 99,
                                path = ITEM_PATH,
                                iface = ITEM_IFACE,
                                member = "Scroll",
                                signature = "is",
                                body = scrollBody,
                            ),
                        )

                        val scrollReply = readMessage()
                        assertEquals(DbusMessage.TYPE_METHOD_RETURN, scrollReply.type)
                        assertEquals(99, scrollReply.replySerial)
                        assertEquals("", scrollReply.signature.orEmpty())
                        assertEquals(0, scrollReply.body.size)
                        assertEquals(-120 to "vertical", scrolls.poll(3, TimeUnit.SECONDS))
                    }
                }
            }
        } finally {
            Files.deleteIfExists(path)
            Files.delete(dir)
        }
    }

    @Test(timeout = 15000)
    fun volumeUpdateEmitsItemsPropertiesUpdatedAndTriggersAboutToShowRefreshOverDbus() {
        if (!System.getProperty("os.name").startsWith("Linux")) return
        val dir = Files.createTempDirectory("sni-props")
        val path = dir.resolve("bus")
        val availability = LinkedBlockingQueue<Boolean>()
        val initial = desktopTrayState(AppUiState())
        val updated = desktopTrayState(AppUiState(player = PlayerUiState(volume = 0.55f)))
        val icon = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
        try {
            ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
                server.bind(UnixDomainSocketAddress.of(path))
                LinuxTray(icon, initial, {}, availability::add).use { tray ->
                    tray.start(path)
                    server.accept().use { peer ->
                        val input = DataInputStream(Channels.newInputStream(peer))
                        val output = Channels.newOutputStream(peer)
                        fun readLine() {
                            while (input.readUnsignedByte() != '\n'.code) {}
                        }
                        fun readMessage(): DbusMessage {
                            val header = ByteArray(16).also(input::readFully)
                            val lengths = DbusReader(header, true, initialPos = 4)
                            val bodySize = lengths.readUint32()
                            lengths.readUint32() // serial
                            val fieldsSize = lengths.readUint32()
                            val rest = ByteArray(((fieldsSize + 7) and -8) + bodySize).also(input::readFully)
                            return DbusMessage.decode(header + rest)
                        }
                        fun readCall(expected: String): Int {
                            val msg = readMessage()
                            assertEquals(expected, msg.member)
                            return msg.serial
                        }
                        fun reply(serial: Int, signature: String? = null, body: ByteArray = byteArrayOf()) {
                            output.write(DbusMessage.encode(DbusMessage.TYPE_METHOD_RETURN, serial,
                                replySerial = serial, signature = signature, body = body))
                        }
                        readLine() // AUTH EXTERNAL
                        output.write("OK 0123456789abcdef0123456789abcdef\r\n".toByteArray())
                        readLine() // BEGIN
                        reply(readCall("Hello"), "s", DbusWriter().apply { writeString(":1.1") }.toByteArray())
                        repeat(2) { reply(readCall("AddMatch")) }
                        reply(readCall("Get"), "v", DbusWriter().apply {
                            writeVariant("b") { writeBoolean(true) }
                        }.toByteArray())
                        reply(readCall("RegisterStatusNotifierItem"))
                        assertEquals(true, availability.poll(3, TimeUnit.SECONDS))

                        tray.update(updated)

                        val propsSignal = readMessage()
                        assertEquals(DbusMessage.TYPE_SIGNAL, propsSignal.type)
                        assertEquals(MENU_PATH, propsSignal.path)
                        assertEquals(MENU_IFACE, propsSignal.iface)
                        assertEquals("ItemsPropertiesUpdated", propsSignal.member)
                        assertEquals("a(ia{sv})a(ias)", propsSignal.signature)
                        with(DbusReader(propsSignal.body, propsSignal.littleEndian)) {
                            val updatedLen = readUint32()
                            align(8)
                            val updatedEnd = pos + updatedLen
                            assertEquals(11, readUint32())
                            val dictLen = readUint32()
                            align(8)
                            val dictEnd = pos + dictLen
                            assertEquals("label", readString())
                            assertEquals("s", readSignature())
                            assertEquals("Громкость: 55%", readString())
                            assertEquals(dictEnd, pos)
                            assertEquals(updatedEnd, pos)
                            assertEquals(0, readUint32())
                            align(8)
                            assertEquals(propsSignal.body.size, pos)
                        }

                        val layoutSignal = readMessage()
                        assertEquals(DbusMessage.TYPE_SIGNAL, layoutSignal.type)
                        assertEquals("LayoutUpdated", layoutSignal.member)
                        assertEquals("ui", layoutSignal.signature)
                        with(DbusReader(layoutSignal.body, layoutSignal.littleEndian)) {
                            assertEquals(2, readUint32())
                            assertEquals(0, readUint32())
                        }

                        output.write(DbusMessage.encode(
                            type = DbusMessage.TYPE_METHOD_CALL,
                            serial = 100,
                            path = MENU_PATH,
                            iface = MENU_IFACE,
                            member = "AboutToShow",
                            signature = "i",
                            body = DbusWriter().apply { writeUint32(0) }.toByteArray(),
                        ))
                        val aboutBeforeLayout = readMessage()
                        assertEquals(100, aboutBeforeLayout.replySerial)
                        assertTrue(DbusReader(aboutBeforeLayout.body, aboutBeforeLayout.littleEndian).readBoolean())

                        output.write(DbusMessage.encode(
                            type = DbusMessage.TYPE_METHOD_CALL,
                            serial = 101,
                            path = MENU_PATH,
                            iface = MENU_IFACE,
                            member = "GetLayout",
                            signature = "iias",
                            body = DbusWriter().apply {
                                writeUint32(0)
                                writeUint32(-1)
                                writeArray(4) {}
                            }.toByteArray(),
                        ))
                        val layoutReply = readMessage()
                        assertEquals(101, layoutReply.replySerial)
                        assertEquals(2, DbusReader(layoutReply.body, layoutReply.littleEndian).readUint32())

                        output.write(DbusMessage.encode(
                            type = DbusMessage.TYPE_METHOD_CALL,
                            serial = 102,
                            path = MENU_PATH,
                            iface = MENU_IFACE,
                            member = "AboutToShow",
                            signature = "i",
                            body = DbusWriter().apply { writeUint32(0) }.toByteArray(),
                        ))
                        val aboutAfterLayout = readMessage()
                        assertEquals(102, aboutAfterLayout.replySerial)
                        assertEquals(false, DbusReader(aboutAfterLayout.body, aboutAfterLayout.littleEndian).readBoolean())
                    }
                }
            }
        } finally {
            Files.deleteIfExists(path)
            Files.delete(dir)
        }
    }
}
