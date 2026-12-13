package com.yawave.app.ui.shell

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.atomic.AtomicBoolean

private const val IPC_THREAD_NAME = "yawave-linux-ipc"
private const val IPC_ACTIVATE_TOKEN = "ACTIVATE"
private const val IPC_ACK_LINE = "OK\n"
private const val IPC_MAX_PAYLOAD_BYTES = 16 * 1024
private const val IPC_MAX_ACK_BYTES = 64
private const val IPC_CLIENT_TIMEOUT_MS = 1_500L
private const val IPC_POST_NEWLINE_IDLE_MS = 150L

internal fun isLinuxDesktopOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
    osName.lowercase().contains("linux")

/**
 * Resolves the default Unix domain socket path for Linux single-instance IPC,
 * or returns `null` on non-Linux systems.
 */
fun defaultLinuxSingleInstanceSocketPath(
    osName: String = System.getProperty("os.name").orEmpty(),
    env: Map<String, String> = System.getenv(),
    tmpDir: String = System.getProperty("java.io.tmpdir").orEmpty(),
    userName: String = System.getProperty("user.name").orEmpty(),
): Path? {
    if (!isLinuxDesktopOs(osName)) return null
    val runtimeDir = env["XDG_RUNTIME_DIR"]?.trim()?.takeIf { it.isNotEmpty() }
    if (runtimeDir != null) {
        val dir = Path.of(runtimeDir)
        if (Files.isDirectory(dir)) {
            return dir.resolve("ya-wave.sock")
        }
    }
    val baseTmp = tmpDir.trim().takeIf { it.isNotEmpty() } ?: "/tmp"
    val userOrUid = resolveLinuxUidOrUser(userName)
    return Path.of(baseTmp, "ya-wave-$userOrUid.sock")
}

private fun resolveLinuxUidOrUser(userName: String): String {
    val uid = runCatching {
        Files.getAttribute(Path.of("/proc/self"), "unix:uid")?.toString()?.trim()
    }.getOrNull()?.takeIf { !it.isNullOrEmpty() }
    if (uid != null) return uid
    return userName
        .trim()
        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        .takeIf { it.isNotEmpty() }
        ?: "user"
}

/**
 * Attempts to connect to an already-running YaWave Linux instance over a Unix domain socket,
 * forward command-line arguments (or an activation token if empty), and wait for an `"OK\n"` ack.
 */
fun tryForwardToExistingLinuxInstance(
    args: Array<String>,
    socketPath: Path? = defaultLinuxSingleInstanceSocketPath(),
): Boolean {
    if (socketPath == null || !Files.exists(socketPath)) return false
    return runCatching {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.configureBlocking(false)
            val address = UnixDomainSocketAddress.of(socketPath)
            Selector.open().use { selector ->
                if (!channel.connect(address)) {
                    channel.register(selector, SelectionKey.OP_CONNECT)
                    if (selector.select(IPC_CLIENT_TIMEOUT_MS) <= 0 || !channel.finishConnect()) {
                        return@runCatching false
                    }
                }

                val sanitized = args
                    .map { it.replace("\r", "").replace("\n", "") }
                    .filter { it.isNotEmpty() }
                val payload = if (sanitized.isEmpty()) {
                    "$IPC_ACTIVATE_TOKEN\n"
                } else {
                    sanitized.joinToString("\n") + "\n"
                }

                writeAllNonBlocking(channel, selector, payload.toByteArray(StandardCharsets.UTF_8), IPC_CLIENT_TIMEOUT_MS)
                channel.shutdownOutput()

                val ack = readBoundedAckLine(channel, selector, IPC_CLIENT_TIMEOUT_MS)
                ack == "OK"
            }
        }
    }.getOrDefault(false)
}

/**
 * Unix-domain-socket IPC server that ensures a single running Linux desktop instance
 * and delivers forwarded CLI arguments or window-activation requests.
 */
class LinuxSingleInstanceServer(
    private val socketPath: Path? = defaultLinuxSingleInstanceSocketPath(),
    private val onArgsReceived: (List<String>) -> Unit,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)

    @Volatile
    private var serverChannel: ServerSocketChannel? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var ownsSocket = false

    @Volatile
    var isListening: Boolean = false
        private set

    init {
        startServer()
    }

    private fun startServer() {
        val path = socketPath ?: return
        runCatching {
            if (Files.exists(path)) {
                if (isSocketLive(path)) {
                    return
                }
                Files.deleteIfExists(path)
            }
            path.parent?.let { Files.createDirectories(it) }

            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                server.bind(UnixDomainSocketAddress.of(path))
                applyOwnerOnlyPermissions(path)
            } catch (t: Throwable) {
                runCatching { server.close() }
                throw t
            }
            serverChannel = server
            ownsSocket = true
            isListening = true

            val thread = Thread({ acceptLoop(server) }, IPC_THREAD_NAME).apply {
                isDaemon = true
                start()
            }
            acceptThread = thread
        }
    }

    private fun isSocketLive(path: Path): Boolean = runCatching {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { probe ->
            probe.connect(UnixDomainSocketAddress.of(path))
            true
        }
    }.getOrDefault(false)

    private fun applyOwnerOnlyPermissions(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }

    private fun acceptLoop(server: ServerSocketChannel) {
        while (!closed.get()) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            } catch (_: Throwable) {
                break
            }
            if (client != null) {
                runCatching { handleClient(client) }
            }
        }
    }

    private fun handleClient(client: SocketChannel) {
        client.use { ch ->
            val rawPayload = readClientPayload(ch)
            val lines = rawPayload
                .lineSequence()
                .map { it.trimEnd('\r') }
                .filter { it.isNotEmpty() && it != IPC_ACTIVATE_TOKEN }
                .toList()

            writeAllBlocking(ch, IPC_ACK_LINE.toByteArray(StandardCharsets.US_ASCII))
            runCatching { onArgsReceived(lines) }
        }
    }

    private fun readClientPayload(ch: SocketChannel): String {
        ch.configureBlocking(false)
        val out = ByteArrayOutputStream(256)
        val buf = ByteBuffer.allocate(1024)
        var sawNewline = false
        val deadline = System.currentTimeMillis() + IPC_CLIENT_TIMEOUT_MS

        Selector.open().use { selector ->
            ch.register(selector, SelectionKey.OP_READ)
            while (!closed.get() && out.size() < IPC_MAX_PAYLOAD_BYTES) {
                val remainingMs = deadline - System.currentTimeMillis()
                if (remainingMs <= 0L) break
                val waitMs = if (sawNewline) minOf(remainingMs, IPC_POST_NEWLINE_IDLE_MS) else remainingMs
                val ready = selector.select(waitMs)
                if (ready == 0) {
                    if (sawNewline) break
                    continue
                }
                selector.selectedKeys().clear()

                var eof = false
                while (out.size() < IPC_MAX_PAYLOAD_BYTES) {
                    buf.clear()
                    val maxToRead = minOf(buf.capacity(), IPC_MAX_PAYLOAD_BYTES - out.size())
                    buf.limit(maxToRead)
                    val n = ch.read(buf)
                    if (n < 0) {
                        eof = true
                        break
                    }
                    if (n == 0) break
                    val arr = buf.array()
                    for (i in 0 until n) {
                        if (arr[i] == '\n'.code.toByte()) {
                            sawNewline = true
                        }
                    }
                    out.write(arr, 0, n)
                }
                if (eof) break
            }
        }
        return out.toString(StandardCharsets.UTF_8)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        isListening = false
        runCatching { serverChannel?.close() }
        serverChannel = null
        acceptThread?.interrupt()
        acceptThread = null
        if (ownsSocket) {
            ownsSocket = false
            socketPath?.let { runCatching { Files.deleteIfExists(it) } }
        }
    }
}

private fun writeAllNonBlocking(
    ch: SocketChannel,
    selector: Selector,
    bytes: ByteArray,
    timeoutMs: Long,
) {
    val bb = ByteBuffer.wrap(bytes)
    val key = ch.register(selector, SelectionKey.OP_WRITE)
    val deadline = System.currentTimeMillis() + timeoutMs
    while (bb.hasRemaining()) {
        val n = ch.write(bb)
        if (n > 0) continue
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L) throw IOException("Timed out writing to Linux IPC socket")
        if (selector.select(remaining) == 0) throw IOException("Timed out waiting to write to Linux IPC socket")
        selector.selectedKeys().clear()
    }
    key.interestOps(0)
}

private fun readBoundedAckLine(
    ch: SocketChannel,
    selector: Selector,
    timeoutMs: Long,
): String? {
    val out = ByteArrayOutputStream(16)
    val one = ByteBuffer.allocate(1)
    ch.register(selector, SelectionKey.OP_READ)
    val deadline = System.currentTimeMillis() + timeoutMs

    while (out.size() < IPC_MAX_ACK_BYTES) {
        one.clear()
        val n = ch.read(one)
        if (n < 0) break
        if (n == 0) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) return null
            if (selector.select(remaining) == 0) return null
            selector.selectedKeys().clear()
            continue
        }
        val b = one.get(0).toInt() and 0xFF
        if (b == '\n'.code) {
            return out.toString(StandardCharsets.UTF_8).trimEnd('\r')
        }
        out.write(b)
    }
    return if (out.size() > 0) out.toString(StandardCharsets.UTF_8).trimEnd('\r') else null
}

private fun writeAllBlocking(ch: SocketChannel, bytes: ByteArray) {
    ch.configureBlocking(true)
    val bb = ByteBuffer.wrap(bytes)
    while (bb.hasRemaining()) {
        ch.write(bb)
    }
}
