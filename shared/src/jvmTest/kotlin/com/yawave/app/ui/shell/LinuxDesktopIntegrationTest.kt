package com.yawave.app.ui.shell

import com.yawave.app.ui.i18n.stringsForLang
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
import java.nio.file.attribute.FileTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxDesktopIntegrationTest {

    private fun isLinux(): Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

    @Test(timeout = 15_000)
    fun singleInstanceRoundTripForwardsArgsEmptyActivateAndCleansUpSocket() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-ipc-test")
        val sock = dir.resolve("ya-wave.sock")
        try {
            // No listener yet
            assertFalse(tryForwardToExistingLinuxInstance(arrayOf("--jump-wave"), sock))

            // Stale file at socket path should be cleaned up when server binds
            Files.writeString(sock, "stale")
            assertTrue(Files.exists(sock))

            val received = CopyOnWriteArrayList<List<String>>()
            val latch = CountDownLatch(3)

            LinuxSingleInstanceServer(sock) { args ->
                received.add(args)
                latch.countDown()
            }.use { server ->
                assertTrue(server.isListening)
                assertTrue(Files.exists(sock))

                assertTrue(tryForwardToExistingLinuxInstance(arrayOf("--jump-wave"), sock))
                assertTrue(tryForwardToExistingLinuxInstance(arrayOf("--jump-likes", "--from-tray"), sock))
                assertTrue(tryForwardToExistingLinuxInstance(emptyArray(), sock))

                assertTrue(latch.await(5, TimeUnit.SECONDS))
                assertEquals(
                    listOf(
                        listOf("--jump-wave"),
                        listOf("--jump-likes", "--from-tray"),
                        emptyList(),
                    ),
                    received.toList(),
                )
            }

            assertFalse(Files.exists(sock))
        } finally {
            Files.deleteIfExists(sock)
            Files.deleteIfExists(dir)
        }
    }

    @Test
    fun singleInstanceSocketPathResolvesXdgRuntimeDirFallbackAndNonLinux() {
        val dir = Files.createTempDirectory("yawave-xdg-test")
        try {
            assertNull(defaultLinuxSingleInstanceSocketPath(osName = "Windows 11"))
            assertNull(defaultLinuxSingleInstanceSocketPath(osName = "Mac OS X"))

            val xdgSock = defaultLinuxSingleInstanceSocketPath(
                osName = "Linux",
                env = mapOf("XDG_RUNTIME_DIR" to dir.toString()),
            )
            assertEquals(dir.resolve("ya-wave.sock"), xdgSock)

            val fallbackSock = defaultLinuxSingleInstanceSocketPath(
                osName = "Linux",
                env = emptyMap(),
                tmpDir = dir.toString(),
                userName = "tester",
            )
            assertNotNull(fallbackSock)
            assertEquals(dir, fallbackSock.parent)
            assertTrue(fallbackSock.fileName.toString().startsWith("ya-wave-"))
            assertTrue(fallbackSock.fileName.toString().endsWith(".sock"))
        } finally {
            Files.deleteIfExists(dir)
        }
    }

    @Test(timeout = 15_000)
    fun notificationsClientSendsNotifyWithHintsReplacesIdAndDispatchesActions() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-dbus-notif")
        val busPath = dir.resolve("bus")
        val nextNotifyId = AtomicInteger(101)
        val notifyMessages = LinkedBlockingQueue<DbusMessage>()

        FakeDbusServer(busPath) { msg, reply ->
            when (msg.member) {
                "Hello" -> reply.ok(
                    msg.serial,
                    "s",
                    DbusWriter().apply { writeString(":1.42") }.toByteArray(),
                )
                "AddMatch" -> reply.ok(msg.serial)
                "Notify" -> {
                    notifyMessages.add(msg)
                    val id = nextNotifyId.getAndIncrement()
                    reply.ok(
                        msg.serial,
                        "u",
                        DbusWriter().apply { writeUint32(id) }.toByteArray(),
                    )
                }
            }
        }.use { server ->
            val playPauseCount = AtomicInteger(0)
            val nextCount = AtomicInteger(0)
            val actionLatch = CountDownLatch(2)

            LinuxNotificationsClient(
                socketPath = busPath,
                desktopEntry = "io.github.kajitsy.YaWave",
                onPlayPause = {
                    playPauseCount.incrementAndGet()
                    actionLatch.countDown()
                },
                onNext = {
                    nextCount.incrementAndGet()
                    actionLatch.countDown()
                },
            ).use { client ->
                assertTrue(client.start())

                client.notifyTrack(
                    title = "Группа крови",
                    artist = "Кино",
                    album = "Группа крови",
                    imageFilePath = "file:///tmp/cover1.img",
                    isPlaying = true,
                    langCode = "en",
                )

                val first = notifyMessages.poll(3, TimeUnit.SECONDS)
                assertNotNull(first)
                val firstParsed = decodeNotifyCall(first)
                assertEquals("YaWave", firstParsed.appName)
                assertEquals(0, firstParsed.replacesId)
                assertEquals("io.github.kajitsy.YaWave", firstParsed.appIcon)
                assertEquals("Группа крови", firstParsed.summary)
                assertEquals("Кино — Группа крови", firstParsed.body)
                val enStrings = stringsForLang("en")
                assertEquals(
                    listOf("play-pause", enStrings.pause, "next", enStrings.next),
                    firstParsed.actions,
                )
                assertEquals("x-gnome.music", firstParsed.hints["category"])
                assertEquals("io.github.kajitsy.YaWave", firstParsed.hints["desktop-entry"])
                assertEquals(true, firstParsed.hints["transient"])
                assertEquals(false, firstParsed.hints["resident"])
                assertEquals("file:///tmp/cover1.img", firstParsed.hints["image-path"])
                assertEquals(4500, firstParsed.expireTimeout)

                // Second track must replace notification id=101 and omit image-path when null
                client.notifyTrack(
                    title = "Звезда по имени Солнце",
                    artist = "Кино",
                    album = "",
                    imageFilePath = null,
                    isPlaying = false,
                    langCode = "ru",
                )

                val second = notifyMessages.poll(3, TimeUnit.SECONDS)
                assertNotNull(second)
                val secondParsed = decodeNotifyCall(second)
                assertEquals(101, secondParsed.replacesId)
                assertEquals("Кино", secondParsed.body)
                assertFalse(secondParsed.hints.containsKey("image-path"))

                // Mismatched ID must be ignored; matching ID=102 must dispatch callbacks
                server.sendSignal(
                    path = "/org/freedesktop/Notifications",
                    iface = "org.freedesktop.Notifications",
                    member = "ActionInvoked",
                    signature = "us",
                    body = DbusWriter().apply {
                        writeUint32(999)
                        writeString("next")
                    }.toByteArray(),
                )
                server.sendSignal(
                    path = "/org/freedesktop/Notifications",
                    iface = "org.freedesktop.Notifications",
                    member = "ActionInvoked",
                    signature = "us",
                    body = DbusWriter().apply {
                        writeUint32(102)
                        writeString("next")
                    }.toByteArray(),
                )
                server.sendSignal(
                    path = "/org/freedesktop/Notifications",
                    iface = "org.freedesktop.Notifications",
                    member = "ActionInvoked",
                    signature = "us",
                    body = DbusWriter().apply {
                        writeUint32(102)
                        writeString("play-pause")
                    }.toByteArray(),
                )

                assertTrue(actionLatch.await(5, TimeUnit.SECONDS))
                assertEquals(1, nextCount.get())
                assertEquals(1, playPauseCount.get())
            }
        }
        Files.deleteIfExists(busPath)
        Files.deleteIfExists(dir)
    }

    @Test(timeout = 15_000)
    fun unityLauncherClientBroadcastsThrottledUpdateSignals() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-dbus-unity")
        val busPath = dir.resolve("bus")
        val signals = LinkedBlockingQueue<DbusMessage>()

        FakeDbusServer(busPath) { msg, reply ->
            when (msg.type) {
                DbusMessage.TYPE_METHOD_CALL -> {
                    if (msg.member == "Hello") {
                        reply.ok(msg.serial, "s", DbusWriter().apply { writeString(":1.50") }.toByteArray())
                    } else {
                        reply.ok(msg.serial)
                    }
                }
                DbusMessage.TYPE_SIGNAL -> signals.add(msg)
            }
        }.use {
            LinuxUnityLauncherClient(
                socketPath = busPath,
                desktopEntry = "ya-wave",
            ).use { client ->
                client.updateProgress(visible = true, progress = 0.25)
                client.updateProgress(visible = true, progress = 0.25) // duplicate
                client.updateProgress(visible = true, progress = 0.26) // < 2% step
                client.updateProgress(visible = true, progress = 0.27) // >= 2% step
                client.updateProgress(visible = false, progress = 0.27) // visibility change
                client.updateProgress(visible = false, progress = 0.80) // hidden -> ignored

                val sig1 = signals.poll(3, TimeUnit.SECONDS)
                val sig2 = signals.poll(3, TimeUnit.SECONDS)
                val sig3 = signals.poll(3, TimeUnit.SECONDS)
                assertNotNull(sig1)
                assertNotNull(sig2)
                assertNotNull(sig3)
                assertNull(signals.poll(150, TimeUnit.MILLISECONDS))

                assertEquals("/com/yawave/app", sig1.path)
                assertEquals("com.canonical.Unity.LauncherEntry", sig1.iface)
                assertEquals("Update", sig1.member)
                assertEquals("sa{sv}", sig1.signature)

                val p1 = decodeUnityUpdate(sig1)
                assertEquals("application://ya-wave.desktop", p1.appUri)
                assertEquals(0.25, p1.progress, 1e-6)
                assertEquals(true, p1.progressVisible)

                val p2 = decodeUnityUpdate(sig2)
                assertEquals(0.27, p2.progress, 1e-6)
                assertEquals(true, p2.progressVisible)

                val p3 = decodeUnityUpdate(sig3)
                assertEquals(0.27, p3.progress, 1e-6)
                assertEquals(false, p3.progressVisible)
            }
        }
        Files.deleteIfExists(busPath)
        Files.deleteIfExists(dir)
    }

    @Test(timeout = 15_000)
    fun suspendInhibitorAcquiresAndReleasesExactCookieOnUninhibitAndClose() {
        if (!isLinux()) return
        val dir = Files.createTempDirectory("yawave-dbus-inhibit")
        val busPath = dir.resolve("bus")
        val nextCookie = AtomicInteger(7331)
        val inhibitReasons = CopyOnWriteArrayList<Pair<String, String>>()
        val uninhibitCookies = LinkedBlockingQueue<Int>()

        FakeDbusServer(busPath) { msg, reply ->
            when (msg.member) {
                "Hello" -> reply.ok(msg.serial, "s", DbusWriter().apply { writeString(":1.77") }.toByteArray())
                "Inhibit" -> {
                    val r = DbusReader(msg.body, msg.littleEndian)
                    inhibitReasons.add(r.readString() to r.readString())
                    val cookie = nextCookie.getAndIncrement()
                    reply.ok(msg.serial, "u", DbusWriter().apply { writeUint32(cookie) }.toByteArray())
                }
                "UnInhibit" -> {
                    val cookie = DbusReader(msg.body, msg.littleEndian).readUint32()
                    uninhibitCookies.add(cookie)
                    reply.ok(msg.serial)
                }
            }
        }.use {
            val inhibitor = LinuxSuspendInhibitor(socketPath = busPath)
            inhibitor.setInhibited(true, "Downloading offline tracks")
            inhibitor.setInhibited(true, "Duplicate ignored")
            assertEquals(listOf("YaWave" to "Downloading offline tracks"), inhibitReasons.toList())

            inhibitor.setInhibited(false)
            inhibitor.setInhibited(false)
            assertEquals(7331, uninhibitCookies.poll(3, TimeUnit.SECONDS))

            // Second inhibit must release automatically on close()
            inhibitor.setInhibited(true, "Downloading reserve")
            inhibitor.close()
            assertEquals(7332, uninhibitCookies.poll(3, TimeUnit.SECONDS))
            assertNull(uninhibitCookies.poll(150, TimeUnit.MILLISECONDS))
        }
        Files.deleteIfExists(busPath)
        Files.deleteIfExists(dir)
    }

    @Test
    fun desktopEntryAndArtworkCacheResolveAndPruneOldFiles() {
        assertEquals("ya-wave", resolveLinuxDesktopEntry(emptyMap()))
        assertEquals("ya-wave", resolveLinuxDesktopEntry(mapOf("FLATPAK_ID" to "   ")))
        assertEquals(
            "io.github.kajitsy.YaWave",
            resolveLinuxDesktopEntry(mapOf("FLATPAK_ID" to "io.github.kajitsy.YaWave")),
        )

        val cacheDir = Files.createTempDirectory("yawave-cover-cache")
        try {
            val bytes = byteArrayOf(1, 2, 3, 4, 5)
            val uris = mutableListOf<String>()
            for (i in 1..12) {
                val uri = cacheLinuxArtworkFile("https://example.com/cover/$i.jpg", bytes, cacheDir)
                assertNotNull(uri)
                assertTrue(uri.startsWith("file://"))
                val file = Path.of(java.net.URI(uri))
                assertTrue(Files.exists(file))
                assertEquals(bytes.toList(), Files.readAllBytes(file).toList())
                // Set deterministic ascending mtimes so pruning order is independent of FS granularity
                Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000L + i * 1_000L))
                uris.add(uri)
            }

            val remaining = Files.list(cacheDir).use { stream ->
                stream.filter { Files.isRegularFile(it) }.toList()
            }
            assertEquals(10, remaining.size)
            // Oldest two (#1 and #2) were pruned; newest (#12) is retained
            assertFalse(Files.exists(Path.of(java.net.URI(uris.first()))))
            assertTrue(Files.exists(Path.of(java.net.URI(uris.last()))))
        } finally {
            Files.walk(cacheDir).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    @Test
    fun nonReparentingAwtWorkaroundDetectsTilingWmsAndRespectsOverrides() {
        // Socket env vars
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("HYPRLAND_INSTANCE_SIGNATURE" to "abc123"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("SWAYSOCK" to "/run/user/1000/sway-ipc.sock"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("NIRI_SOCKET" to "/run/user/1000/niri.sock"),
            ),
        )
        assertFalse(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("HYPRLAND_INSTANCE_SIGNATURE" to "   "),
            ),
        )

        // Desktop session tokens
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("XDG_CURRENT_DESKTOP" to "Hyprland"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("XDG_CURRENT_DESKTOP" to "wlroots:sway"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("XDG_CURRENT_DESKTOP" to "bspwm"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("XDG_SESSION_DESKTOP" to "niri"),
            ),
        )
        assertTrue(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf("DESKTOP_SESSION" to "dwm, custom"),
            ),
        )

        // Reparenting WMs / DEs must remain false
        for (desktop in listOf("KDE", "XFCE", "GNOME", "i3", "Cinnamon", "Openbox")) {
            assertFalse(
                shouldEnableLinuxNonReparentingAwt(
                    osName = "Linux",
                    env = mapOf("XDG_CURRENT_DESKTOP" to desktop),
                ),
                "Expected false for reparenting desktop $desktop",
            )
        }
        assertFalse(shouldEnableLinuxNonReparentingAwt(osName = "Linux", env = emptyMap()))

        // Explicit _JAVA_AWT_WM_NONREPARENTING always wins (even "0" or empty)
        assertFalse(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf(
                    "_JAVA_AWT_WM_NONREPARENTING" to "0",
                    "HYPRLAND_INSTANCE_SIGNATURE" to "abc123",
                    "XDG_CURRENT_DESKTOP" to "Hyprland",
                ),
            ),
        )
        assertFalse(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Linux",
                env = mapOf(
                    "_JAVA_AWT_WM_NONREPARENTING" to "",
                    "XDG_CURRENT_DESKTOP" to "sway",
                ),
            ),
        )

        // Non-Linux OS must remain false
        assertFalse(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Windows 11",
                env = mapOf("XDG_CURRENT_DESKTOP" to "Hyprland"),
            ),
        )
        assertFalse(
            shouldEnableLinuxNonReparentingAwt(
                osName = "Mac OS X",
                env = mapOf("HYPRLAND_INSTANCE_SIGNATURE" to "abc123"),
            ),
        )
    }

    private data class DecodedNotify(
        val appName: String,
        val replacesId: Int,
        val appIcon: String,
        val summary: String,
        val body: String,
        val actions: List<String>,
        val hints: Map<String, Any?>,
        val expireTimeout: Int,
    )

    private fun decodeNotifyCall(msg: DbusMessage): DecodedNotify {
        val r = DbusReader(msg.body, msg.littleEndian)
        val appName = r.readString()
        val replacesId = r.readUint32()
        val appIcon = r.readString()
        val summary = r.readString()
        val body = r.readString()

        val actionsLen = r.readUint32()
        val actionsEnd = r.pos + actionsLen
        val actions = mutableListOf<String>()
        while (r.pos < actionsEnd) {
            actions.add(r.readString())
        }

        val hintsLen = r.readUint32()
        r.align(8)
        val hintsEnd = r.pos + hintsLen
        val hints = mutableMapOf<String, Any?>()
        while (r.pos < hintsEnd) {
            r.align(8)
            val key = r.readString()
            val sig = r.readSignature()
            hints[key] = when (sig) {
                "s" -> r.readString()
                "b" -> r.readUint32() != 0
                else -> error("Unexpected hint signature: $sig")
            }
        }

        val expireTimeout = r.readUint32()
        return DecodedNotify(appName, replacesId, appIcon, summary, body, actions, hints, expireTimeout)
    }

    private data class DecodedUnityUpdate(
        val appUri: String,
        val progress: Double,
        val progressVisible: Boolean,
    )

    private fun decodeUnityUpdate(msg: DbusMessage): DecodedUnityUpdate {
        val r = DbusReader(msg.body, msg.littleEndian)
        val appUri = r.readString()
        val dictLen = r.readUint32()
        r.align(8)
        val dictEnd = r.pos + dictLen
        var progress = -1.0
        var progressVisible = false
        while (r.pos < dictEnd) {
            r.align(8)
            val key = r.readString()
            val sig = r.readSignature()
            when (key) {
                "progress" -> {
                    assertEquals("d", sig)
                    progress = r.readDouble()
                }
                "progress-visible" -> {
                    assertEquals("b", sig)
                    progressVisible = r.readUint32() != 0
                }
                else -> r.skipValue(sig)
            }
        }
        return DecodedUnityUpdate(appUri, progress, progressVisible)
    }

    private fun interface ReplySender {
        fun send(serial: Int, signature: String?, body: ByteArray)
    }

    private fun ReplySender.ok(serial: Int, signature: String? = null, body: ByteArray = ByteArray(0)) =
        send(serial, signature, body)

    private class FakeDbusServer(
        path: Path,
        private val onMessage: (message: DbusMessage, reply: ReplySender) -> Unit,
    ) : AutoCloseable {
        private val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply {
            bind(UnixDomainSocketAddress.of(path))
        }
        private val writeLock = Any()

        @Volatile
        private var peerOutput: OutputStream? = null

        @Volatile
        private var peerChannel: SocketChannel? = null

        @Volatile
        private var closed = false
        private val replySerialCounter = AtomicInteger(1)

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
                            serial = replySerialCounter.getAndIncrement(),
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
                        r.readUint32() // serial
                        val fieldsLen = r.readUint32()
                        val rest = ByteArray(((fieldsLen + 7) and -8) + bodyLen)
                        if (rest.isNotEmpty()) {
                            input.readFully(rest)
                        }
                        val decoded = DbusMessage.decode(header + rest)
                        onMessage(decoded, ReplySender { serial, sig, body ->
                            sendReply(serial, sig, body)
                        })
                    }
                }
            } catch (_: Throwable) {
            }
        }, "yawave-fake-dbus").apply {
            isDaemon = true
            start()
        }

        fun sendSignal(
            path: String,
            iface: String,
            member: String,
            signature: String? = null,
            body: ByteArray = ByteArray(0),
        ) {
            val out = peerOutput ?: return
            val encoded = DbusMessage.encode(
                type = DbusMessage.TYPE_SIGNAL,
                serial = replySerialCounter.getAndIncrement(),
                path = path,
                iface = iface,
                member = member,
                signature = signature,
                body = body,
            )
            synchronized(writeLock) {
                out.write(encoded)
                out.flush()
            }
        }

        override fun close() {
            closed = true
            runCatching { peerChannel?.close() }
            runCatching { server.close() }
            thread.interrupt()
        }
    }
}
