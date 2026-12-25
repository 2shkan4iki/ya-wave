package com.yawave.app.ui.shell

import com.yawave.app.ui.state.RepeatMode
import java.io.DataInputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MprisDbusClientTest {

    private fun isLinux(): Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

    @Test(timeout = 15_000)
    fun desktopEntryCanRaiseCanQuitAndRaiseQuitCallbacksWork() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-mpris-root")
        val busPath1 = dir.resolve("bus1")
        val busPath2 = dir.resolve("bus2")
        try {
            // 1. Default native desktopEntry without Raise/Quit hooks
            FakeMprisDbusBroker(busPath1).use { broker ->
                MprisMediaController(
                    callbacks = baseCallbacks(),
                    busNamePrefix = "org.mpris.MediaPlayer2.yawave_test",
                    socketPath = busPath1,
                    desktopEntry = resolveLinuxDesktopEntry(emptyMap()),
                ).use { controller ->
                    assertTrue(controller.start())
                    assertTrue(broker.awaitConnected())

                    assertEquals(false, decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "CanRaise")))
                    assertEquals(false, decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "CanQuit")))
                    assertEquals("ya-wave", decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "DesktopEntry")))

                    val raiseReply = broker.call("org.mpris.MediaPlayer2", "Raise")
                    assertEquals(DbusMessage.TYPE_METHOD_RETURN, raiseReply.type)
                }
            }

            // 2. Flatpak desktopEntry with Raise/Quit hooks wired
            val events = CopyOnWriteArrayList<String>()
            FakeMprisDbusBroker(busPath2).use { broker ->
                MprisMediaController(
                    callbacks = baseCallbacks().copy(
                        onRaise = { events.add("raise") },
                        onQuit = { events.add("quit") },
                    ),
                    busNamePrefix = "org.mpris.MediaPlayer2.yawave_test",
                    socketPath = busPath2,
                    desktopEntry = resolveLinuxDesktopEntry(mapOf("FLATPAK_ID" to "io.github.kajitsy.YaWave")),
                ).use { controller ->
                    assertTrue(controller.start())
                    assertTrue(broker.awaitConnected())

                    assertEquals(true, decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "CanRaise")))
                    assertEquals(true, decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "CanQuit")))
                    assertEquals(
                        "io.github.kajitsy.YaWave",
                        decodeVariant(broker.getProp("org.mpris.MediaPlayer2", "DesktopEntry")),
                    )

                    assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.call("org.mpris.MediaPlayer2", "Raise").type)
                    assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.call("org.mpris.MediaPlayer2", "Quit").type)
                    assertEquals(listOf("raise", "quit"), events.toList())
                }
            }
        } finally {
            Files.deleteIfExists(busPath1)
            Files.deleteIfExists(busPath2)
            Files.deleteIfExists(dir)
        }
    }

    @Test(timeout = 15_000)
    fun seekSetPositionAndEmitSeekedClampAndVerifyTrackId() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-mpris-seek")
        val busPath = dir.resolve("bus")
        val seekedTargets = CopyOnWriteArrayList<Float>()

        FakeMprisDbusBroker(busPath).use { broker ->
            MprisMediaController(
                callbacks = baseCallbacks().copy(
                    onSeekToSec = { seekedTargets.add(it) },
                ),
                busNamePrefix = "org.mpris.MediaPlayer2.yawave_test",
                socketPath = busPath,
            ).use { controller ->
                assertTrue(controller.start())
                assertTrue(broker.awaitConnected())

                // No track loaded -> CanSeek = false
                assertEquals(false, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "CanSeek")))

                val meta = sampleMetadata(trackId = "track:42", durationMs = 120_000L, positionMs = 30_000L)
                controller.updateMetadata(meta)
                broker.drainSignals()

                assertEquals(true, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "CanSeek")))

                // Positive Seek (+15s -> 45s)
                val seekPlusReply = broker.call("org.mpris.MediaPlayer2.Player", "Seek", "x") {
                    writeInt64(15_000_000L)
                }
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, seekPlusReply.type)
                assertEquals(45_000_000L, broker.awaitSeekedUs())

                // Negative Seek beyond 0 (-100s -> 0s)
                val seekNegReply = broker.call("org.mpris.MediaPlayer2.Player", "Seek", "x") {
                    writeInt64(-100_000_000L)
                }
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, seekNegReply.type)
                assertEquals(0L, broker.awaitSeekedUs())

                // Positive Seek beyond duration (+500s -> 120s)
                val seekMaxReply = broker.call("org.mpris.MediaPlayer2.Player", "Seek", "x") {
                    writeInt64(500_000_000L)
                }
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, seekMaxReply.type)
                assertEquals(120_000_000L, broker.awaitSeekedUs())

                // Mismatched trackId SetPosition -> ignored cleanly, no callback, no Seeked signal
                val mismatchedReply = broker.call("org.mpris.MediaPlayer2.Player", "SetPosition", "ox") {
                    writeObjectPath("/com/yawave/track/other_track")
                    writeInt64(60_000_000L)
                }
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, mismatchedReply.type)
                assertNull(broker.pollSignal(150))

                // Matching trackId SetPosition (60s)
                val validTrackPath = sanitizeMprisTrackPath(meta.trackId)
                val setPosReply = broker.call("org.mpris.MediaPlayer2.Player", "SetPosition", "ox") {
                    writeObjectPath(validTrackPath)
                    writeInt64(60_000_000L)
                }
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, setPosReply.type)
                assertEquals(60_000_000L, broker.awaitSeekedUs())

                // SetPosition clamping below 0 and above duration
                broker.call("org.mpris.MediaPlayer2.Player", "SetPosition", "ox") {
                    writeObjectPath(validTrackPath)
                    writeInt64(-5_000_000L)
                }
                assertEquals(0L, broker.awaitSeekedUs())

                broker.call("org.mpris.MediaPlayer2.Player", "SetPosition", "ox") {
                    writeObjectPath(validTrackPath)
                    writeInt64(999_000_000L)
                }
                assertEquals(120_000_000L, broker.awaitSeekedUs())

                assertEquals(listOf(45f, 0f, 120f, 60f, 0f, 120f), seekedTargets.toList())

                // Direct emitSeeked(positionMs)
                controller.emitSeeked(42_500L)
                assertEquals(42_500_000L, broker.awaitSeekedUs())
            }
        }
        Files.deleteIfExists(busPath)
        Files.deleteIfExists(dir)
    }

    @Test(timeout = 15_000)
    fun propertiesSetAndPropertiesChangedReflectShuffleLoopStatusVolumeAndArtUrlOverride() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-mpris-props")
        val busPath = dir.resolve("bus")
        val shuffleEvents = CopyOnWriteArrayList<Boolean>()
        val repeatEvents = CopyOnWriteArrayList<RepeatMode>()
        val volumeEvents = CopyOnWriteArrayList<Float>()
        var currentVolume = 0.65f

        FakeMprisDbusBroker(busPath).use { broker ->
            MprisMediaController(
                callbacks = baseCallbacks().copy(
                    onSetShuffle = { shuffleEvents.add(it) },
                    onSetRepeatMode = { repeatEvents.add(it) },
                    onSetVolume = { volumeEvents.add(it) },
                ),
                busNamePrefix = "org.mpris.MediaPlayer2.yawave_test",
                socketPath = busPath,
                volumeProvider = { currentVolume },
            ).use { controller ->
                assertTrue(controller.start())
                assertTrue(broker.awaitConnected())

                val meta = sampleMetadata(
                    trackId = "101",
                    durationMs = 180_000L,
                    positionMs = 10_000L,
                    isShuffled = false,
                    repeatMode = RepeatMode.Off,
                )
                controller.updateMetadata(meta)
                val initialChanged = broker.awaitPropertiesChanged()
                assertEquals(false, initialChanged["Shuffle"])
                assertEquals("None", initialChanged["LoopStatus"])
                assertEquals(0.65, initialChanged["Volume"] as Double, 1e-4)

                // Properties.Set for Shuffle, LoopStatus, Volume
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "Shuffle", "b") { writeBoolean(true) }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "LoopStatus", "s") { writeString("Track") }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "LoopStatus", "s") { writeString("Playlist") }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "LoopStatus", "s") { writeString("None") }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "Volume", "d") { writeDouble(0.42) }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "Volume", "d") { writeDouble(1.8) }.type)
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, broker.setProp("org.mpris.MediaPlayer2.Player", "Volume", "d") { writeDouble(-0.5) }.type)

                assertEquals(listOf(true), shuffleEvents.toList())
                assertEquals(listOf(RepeatMode.One, RepeatMode.All, RepeatMode.Off), repeatEvents.toList())
                assertEquals(listOf(0.42f, 1f, 0f), volumeEvents.toList())

                // Invalid / read-only Properties.Set returns InvalidArgs
                val badLoop = broker.setProp("org.mpris.MediaPlayer2.Player", "LoopStatus", "s") { writeString("Bogus") }
                assertEquals(DbusMessage.TYPE_ERROR, badLoop.type)
                assertEquals("org.freedesktop.DBus.Error.InvalidArgs", badLoop.errorName)

                val readOnlyRate = broker.setProp("org.mpris.MediaPlayer2.Player", "Rate", "d") { writeDouble(2.0) }
                assertEquals(DbusMessage.TYPE_ERROR, readOnlyRate.type)
                assertEquals("org.freedesktop.DBus.Error.InvalidArgs", readOnlyRate.errorName)

                // Update metadata with Shuffle, RepeatMode, and local file:// artUrlOverride
                currentVolume = 0.8f
                controller.updateMetadata(
                    meta.copy(isShuffled = true, repeatMode = RepeatMode.One),
                    artUrlOverride = "file:///tmp/cached_cover.img",
                )
                val updatedChanged = broker.awaitPropertiesChanged()
                assertEquals(true, updatedChanged["Shuffle"])
                assertEquals("Track", updatedChanged["LoopStatus"])
                @Suppress("UNCHECKED_CAST")
                val metaMap = updatedChanged["Metadata"] as Map<String, Any?>
                assertEquals("file:///tmp/cached_cover.img", metaMap["mpris:artUrl"])

                // Get Volume reflects volumeProvider
                assertEquals(0.8, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "Volume")) as Double, 1e-4)

                // DJ tempo matching: Rate reflects playbackRate (1.08), MinimumRate=0.5, MaximumRate=2.0
                assertEquals(0.5, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "MinimumRate")) as Double, 1e-4)
                assertEquals(2.0, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "MaximumRate")) as Double, 1e-4)

                controller.updateMetadata(meta.copy(playbackRate = 1.08f, isBuffering = false))
                val djRateChanged = broker.awaitPropertiesChanged()
                assertEquals(1.08, djRateChanged["Rate"] as Double, 1e-3)
                assertEquals(1.08, decodeVariant(broker.getProp("org.mpris.MediaPlayer2.Player", "Rate")) as Double, 1e-3)

                // Buffering pauses MPRIS Rate to 0.0
                controller.updateMetadata(meta.copy(playbackRate = 1.08f, isBuffering = true))
                val bufferingChanged = broker.awaitPropertiesChanged()
                assertEquals(0.0, bufferingChanged["Rate"] as Double, 1e-4)

                // Introspect XML advertises Seek, SetPosition, Seeked, and readwrite props
                val introspectReply = broker.call("org.freedesktop.DBus.Introspectable", "Introspect")
                assertEquals(DbusMessage.TYPE_METHOD_RETURN, introspectReply.type)
                val xml = DbusReader(introspectReply.body, introspectReply.littleEndian).readString()
                assertTrue(xml.contains("""<method name="Seek">"""))
                assertTrue(xml.contains("""<method name="SetPosition">"""))
                assertTrue(xml.contains("""<signal name="Seeked">"""))
                assertTrue(xml.contains("""<property name="Shuffle" type="b" access="readwrite"/>"""))
                assertTrue(xml.contains("""<property name="LoopStatus" type="s" access="readwrite"/>"""))
                assertTrue(xml.contains("""<property name="Volume" type="d" access="readwrite"/>"""))
            }
        }
        Files.deleteIfExists(busPath)
        Files.deleteIfExists(dir)
    }

    private fun baseCallbacks() = MprisCallbacks(
        onPlay = {},
        onPause = {},
        onPlayPause = {},
        onStop = {},
        onNext = {},
        onPrevious = {},
    )

    private fun sampleMetadata(
        trackId: String,
        durationMs: Long,
        positionMs: Long,
        isShuffled: Boolean = false,
        repeatMode: RepeatMode = RepeatMode.Off,
    ) = PlatformMediaMetadata(
        trackId = trackId,
        title = "Test Title",
        artists = listOf("Artist A"),
        album = "Test Album",
        coverUrl = "https://example.com/cover.jpg",
        durationMs = durationMs,
        positionMs = positionMs,
        isPlaying = true,
        canGoNext = true,
        canGoPrevious = true,
        isShuffled = isShuffled,
        repeatMode = repeatMode,
    )

    private fun decodeVariant(reply: DbusMessage): Any? {
        assertEquals(DbusMessage.TYPE_METHOD_RETURN, reply.type, "Expected METHOD_RETURN, got error: ${reply.errorName}")
        val r = DbusReader(reply.body, reply.littleEndian)
        return readVariantValue(r)
    }

    private fun readVariantValue(r: DbusReader): Any? {
        val sig = r.readSignature()
        return readValue(r, sig)
    }

    private fun readValue(r: DbusReader, sig: String): Any? = when (sig) {
        "b" -> r.readBoolean()
        "s", "o" -> r.readString()
        "x" -> r.readInt64()
        "d" -> r.readDouble()
        "u", "i" -> r.readUint32()
        "as" -> {
            val len = r.readUint32()
            val end = r.pos + len
            val list = mutableListOf<String>()
            while (r.pos < end) list.add(r.readString())
            list
        }
        "a{sv}" -> {
            val len = r.readUint32()
            r.align(8)
            val end = r.pos + len
            val map = linkedMapOf<String, Any?>()
            while (r.pos < end) {
                r.align(8)
                val k = r.readString()
                val v = readVariantValue(r)
                map[k] = v
            }
            map
        }
        else -> error("Unsupported test D-Bus signature: $sig")
    }

    private inner class FakeMprisDbusBroker(path: Path) : AutoCloseable {
        private val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply {
            bind(UnixDomainSocketAddress.of(path))
        }
        private val writeLock = Any()
        private val serialCounter = AtomicInteger(1)
        private val pendingReplies = ConcurrentHashMap<Int, CompletableFuture<DbusMessage>>()
        private val signals = LinkedBlockingQueue<DbusMessage>()
        private val connectedFuture = CompletableFuture<Boolean>()

        @Volatile
        private var peerOutput: OutputStream? = null

        @Volatile
        private var peerChannel: SocketChannel? = null

        @Volatile
        private var closed = false

        private val thread = Thread({
            try {
                val peer = server.accept()
                peerChannel = peer
                peer.use { ch ->
                    val input = DataInputStream(Channels.newInputStream(ch))
                    val output = Channels.newOutputStream(ch)
                    peerOutput = output

                    fun readLine() {
                        while (input.readUnsignedByte() != '\n'.code) {
                        }
                    }

                    fun sendReply(reqSerial: Int, signature: String? = null, body: ByteArray = ByteArray(0)) {
                        val encoded = DbusMessage.encode(
                            type = DbusMessage.TYPE_METHOD_RETURN,
                            serial = serialCounter.getAndIncrement(),
                            replySerial = reqSerial,
                            signature = signature,
                            body = body,
                        )
                        synchronized(writeLock) {
                            output.write(encoded)
                            output.flush()
                        }
                    }

                    readLine() // AUTH EXTERNAL
                    synchronized(writeLock) {
                        output.write("OK 0123456789abcdef0123456789abcdef\r\n".toByteArray())
                        output.flush()
                    }
                    readLine() // BEGIN

                    while (!closed) {
                        val header = ByteArray(16)
                        try {
                            input.readFully(header)
                        } catch (_: EOFException) {
                            break
                        }
                        val r = DbusReader(header, header[0].toInt().toChar() == 'l', initialPos = 4)
                        val bodyLen = r.readUint32()
                        r.readUint32()
                        val fieldsLen = r.readUint32()
                        val rest = ByteArray(((fieldsLen + 7) and -8) + bodyLen)
                        if (rest.isNotEmpty()) {
                            input.readFully(rest)
                        }
                        val msg = DbusMessage.decode(header + rest)
                        when (msg.type) {
                            DbusMessage.TYPE_METHOD_CALL -> {
                                when (msg.member) {
                                    "Hello" -> sendReply(
                                        msg.serial,
                                        "s",
                                        DbusWriter().apply { writeString(":1.100") }.toByteArray(),
                                    )
                                    "RequestName" -> {
                                        sendReply(
                                            msg.serial,
                                            "u",
                                            DbusWriter().apply { writeUint32(1) }.toByteArray(),
                                        )
                                        connectedFuture.complete(true)
                                    }
                                    else -> sendReply(msg.serial)
                                }
                            }
                            DbusMessage.TYPE_METHOD_RETURN,
                            DbusMessage.TYPE_ERROR,
                            -> {
                                msg.replySerial?.let { pendingReplies.remove(it)?.complete(msg) }
                            }
                            DbusMessage.TYPE_SIGNAL -> {
                                signals.add(msg)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                connectedFuture.complete(false)
            }
        }, "yawave-fake-mpris-broker").apply {
            isDaemon = true
            start()
        }

        fun awaitConnected(): Boolean = connectedFuture.get(5, TimeUnit.SECONDS)

        fun call(
            iface: String,
            member: String,
            signature: String? = null,
            bodyWriter: DbusWriter.() -> Unit = {},
        ): DbusMessage {
            val out = peerOutput ?: error("Broker not connected")
            val serial = serialCounter.getAndIncrement()
            val future = CompletableFuture<DbusMessage>()
            pendingReplies[serial] = future
            val encoded = DbusMessage.encode(
                type = DbusMessage.TYPE_METHOD_CALL,
                serial = serial,
                path = "/org/mpris/MediaPlayer2",
                iface = iface,
                member = member,
                destination = ":1.100",
                signature = signature,
                body = DbusWriter().apply(bodyWriter).toByteArray(),
            )
            synchronized(writeLock) {
                out.write(encoded)
                out.flush()
            }
            return future.get(5, TimeUnit.SECONDS)
        }

        fun getProp(iface: String, prop: String): DbusMessage =
            call("org.freedesktop.DBus.Properties", "Get", "ss") {
                writeString(iface)
                writeString(prop)
            }

        fun setProp(
            iface: String,
            prop: String,
            valueSig: String,
            valueWriter: DbusWriter.() -> Unit,
        ): DbusMessage = call("org.freedesktop.DBus.Properties", "Set", "ssv") {
            writeString(iface)
            writeString(prop)
            writeVariant(valueSig, valueWriter)
        }

        fun pollSignal(timeoutMs: Long = 3000L): DbusMessage? =
            signals.poll(timeoutMs, TimeUnit.MILLISECONDS)

        fun drainSignals() {
            signals.clear()
        }

        fun awaitSeekedUs(): Long {
            while (true) {
                val sig = pollSignal() ?: error("Timed out waiting for Seeked signal")
                if (sig.iface == "org.mpris.MediaPlayer2.Player" && sig.member == "Seeked") {
                    return DbusReader(sig.body, sig.littleEndian).readInt64()
                }
            }
        }

        fun awaitPropertiesChanged(): Map<String, Any?> {
            while (true) {
                val sig = pollSignal() ?: error("Timed out waiting for PropertiesChanged signal")
                if (sig.iface == "org.freedesktop.DBus.Properties" && sig.member == "PropertiesChanged") {
                    val r = DbusReader(sig.body, sig.littleEndian)
                    val ifaceName = r.readString()
                    assertEquals("org.mpris.MediaPlayer2.Player", ifaceName)
                    @Suppress("UNCHECKED_CAST")
                    return readValue(r, "a{sv}") as Map<String, Any?>
                }
            }
        }

        override fun close() {
            closed = true
            pendingReplies.values.forEach { it.cancel(false) }
            pendingReplies.clear()
            runCatching { peerChannel?.close() }
            runCatching { server.close() }
            thread.interrupt()
        }
    }
}
