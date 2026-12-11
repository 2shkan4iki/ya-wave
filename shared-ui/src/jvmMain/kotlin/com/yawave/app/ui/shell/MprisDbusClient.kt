package com.yawave.app.ui.shell

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal data class MprisCallbacks(
    val onPlay: () -> Unit,
    val onPause: () -> Unit,
    val onPlayPause: () -> Unit,
    val onStop: () -> Unit,
    val onNext: () -> Unit,
    val onPrevious: () -> Unit,
)

internal fun parseDbusSessionUnixPath(
    dbusAddress: String? = System.getenv("DBUS_SESSION_BUS_ADDRESS"),
    xdgRuntimeDir: String? = System.getenv("XDG_RUNTIME_DIR"),
): Path? {
    if (!dbusAddress.isNullOrBlank()) {
        for (entry in dbusAddress.split(';')) {
            val trimmed = entry.trim()
            if (!trimmed.startsWith("unix:")) continue
            val params = trimmed.removePrefix("unix:").split(',')
            for (param in params) {
                val eq = param.indexOf('=')
                if (eq <= 0) continue
                val key = param.substring(0, eq).trim()
                val rawVal = param.substring(eq + 1).trim()
                if (key == "path" && rawVal.isNotEmpty()) {
                    return Path.of(unescapeDbusAddressValue(rawVal))
                }
            }
        }
    }
    if (!xdgRuntimeDir.isNullOrBlank()) {
        val candidate = Path.of(xdgRuntimeDir, "bus")
        if (Files.exists(candidate)) return candidate
    }
    return null
}

private fun unescapeDbusAddressValue(value: String): String {
    if ('%' !in value) return value
    val out = ByteArrayOutputStream(value.length)
    var i = 0
    while (i < value.length) {
        if (value[i] == '%' && i + 2 < value.length) {
            val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (hex != null) {
                out.write(hex)
                i += 3
                continue
            }
        }
        out.write(value[i].code)
        i++
    }
    return out.toString(StandardCharsets.UTF_8)
}

internal fun sanitizeMprisTrackPath(trackId: String?): String {
    if (trackId.isNullOrBlank()) return "/org/mpris/MediaPlayer2/TrackList/NoTrack"
    val clean = buildString(trackId.length) {
        for (ch in trackId) {
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_') {
                append(ch)
            } else {
                append('_')
            }
        }
    }.ifEmpty { "current" }
    return "/com/yawave/track/$clean"
}

/**
 * Minimal little-endian D-Bus wire-protocol buffer.
 */
internal class DbusWriter {
    private var buf = ByteArray(256)
    var size: Int = 0
        private set

    private fun ensureCapacity(extra: Int) {
        val needed = size + extra
        if (needed <= buf.size) return
        var newCap = buf.size * 2
        while (newCap < needed) newCap *= 2
        buf = buf.copyOf(newCap)
    }

    fun align(boundary: Int) {
        val rem = size % boundary
        if (rem != 0) {
            val pad = boundary - rem
            ensureCapacity(pad)
            for (i in 0 until pad) buf[size++] = 0
        }
    }

    fun writeByte(v: Int) {
        ensureCapacity(1)
        buf[size++] = v.toByte()
    }

    fun writeUint32(v: Int) {
        align(4)
        ensureCapacity(4)
        buf[size++] = (v and 0xFF).toByte()
        buf[size++] = ((v ushr 8) and 0xFF).toByte()
        buf[size++] = ((v ushr 16) and 0xFF).toByte()
        buf[size++] = ((v ushr 24) and 0xFF).toByte()
    }

    fun writeBoolean(v: Boolean) = writeUint32(if (v) 1 else 0)

    fun writeInt64(v: Long) {
        align(8)
        ensureCapacity(8)
        for (shift in 0..56 step 8) {
            buf[size++] = ((v ushr shift) and 0xFFL).toByte()
        }
    }

    fun writeDouble(v: Double) = writeInt64(java.lang.Double.doubleToRawLongBits(v))

    fun writeString(s: String) {
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        writeUint32(bytes.size)
        ensureCapacity(bytes.size + 1)
        System.arraycopy(bytes, 0, buf, size, bytes.size)
        size += bytes.size
        buf[size++] = 0
    }

    fun writeObjectPath(path: String) = writeString(path)

    fun writeSignature(sig: String) {
        val bytes = sig.toByteArray(StandardCharsets.US_ASCII)
        writeByte(bytes.size)
        ensureCapacity(bytes.size + 1)
        System.arraycopy(bytes, 0, buf, size, bytes.size)
        size += bytes.size
        buf[size++] = 0
    }

    inline fun writeStruct(block: DbusWriter.() -> Unit) {
        align(8)
        block()
    }

    inline fun writeDictEntry(block: DbusWriter.() -> Unit) {
        align(8)
        block()
    }

    inline fun writeVariant(signature: String, block: DbusWriter.() -> Unit) {
        writeSignature(signature)
        block()
    }

    inline fun writeArray(elementAlign: Int, block: DbusWriter.() -> Unit) {
        align(4)
        val lenPos = size
        writeUint32(0)
        align(elementAlign)
        val contentStart = size
        block()
        val contentLen = size - contentStart
        patchUint32(lenPos, contentLen)
    }

    fun patchUint32(offset: Int, v: Int) {
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    fun writeRaw(bytes: ByteArray) {
        ensureCapacity(bytes.size)
        System.arraycopy(bytes, 0, buf, size, bytes.size)
        size += bytes.size
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

internal class DbusReader(
    private val data: ByteArray,
    private val littleEndian: Boolean,
    initialPos: Int = 0,
) {
    var pos: Int = initialPos
        private set

    fun align(boundary: Int) {
        val rem = pos % boundary
        if (rem != 0) pos += boundary - rem
    }

    fun readByte(): Int {
        if (pos >= data.size) throw EOFException("Unexpected end of D-Bus message")
        return data[pos++].toInt() and 0xFF
    }

    fun readUint32(): Int {
        align(4)
        if (pos + 4 > data.size) throw EOFException("Unexpected end of D-Bus message")
        val b0 = data[pos++].toInt() and 0xFF
        val b1 = data[pos++].toInt() and 0xFF
        val b2 = data[pos++].toInt() and 0xFF
        val b3 = data[pos++].toInt() and 0xFF
        return if (littleEndian) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    fun readString(): String {
        val len = readUint32()
        if (len < 0 || pos + len + 1 > data.size) throw EOFException("Invalid D-Bus string length: $len")
        val s = String(data, pos, len, StandardCharsets.UTF_8)
        pos += len + 1 // skip NUL
        return s
    }

    fun readSignature(): String {
        val len = readByte()
        if (pos + len + 1 > data.size) throw EOFException("Invalid D-Bus signature length: $len")
        val s = String(data, pos, len, StandardCharsets.US_ASCII)
        pos += len + 1 // skip NUL
        return s
    }

    fun skipValue(sig: String) {
        when (sig) {
            "y" -> readByte()
            "b", "i", "u", "h" -> readUint32()
            "n", "q" -> {
                align(2)
                pos += 2
            }
            "x", "t", "d" -> {
                align(8)
                pos += 8
            }
            "s", "o" -> readString()
            "g" -> readSignature()
            else -> throw IOException("Unsupported D-Bus header variant signature: $sig")
        }
    }
}

internal data class DbusMessage(
    val type: Int,
    val flags: Int,
    val serial: Int,
    val path: String? = null,
    val iface: String? = null,
    val member: String? = null,
    val errorName: String? = null,
    val replySerial: Int? = null,
    val destination: String? = null,
    val sender: String? = null,
    val signature: String? = null,
    val body: ByteArray = ByteArray(0),
    val littleEndian: Boolean = true,
) {
    companion object {
        const val TYPE_METHOD_CALL = 1
        const val TYPE_METHOD_RETURN = 2
        const val TYPE_ERROR = 3
        const val TYPE_SIGNAL = 4

        const val FLAG_NO_REPLY_EXPECTED = 1

        private const val FIELD_PATH = 1
        private const val FIELD_INTERFACE = 2
        private const val FIELD_MEMBER = 3
        private const val FIELD_ERROR_NAME = 4
        private const val FIELD_REPLY_SERIAL = 5
        private const val FIELD_DESTINATION = 6
        private const val FIELD_SENDER = 7
        private const val FIELD_SIGNATURE = 8

        fun encode(
            type: Int,
            serial: Int,
            flags: Int = 0,
            path: String? = null,
            iface: String? = null,
            member: String? = null,
            errorName: String? = null,
            replySerial: Int? = null,
            destination: String? = null,
            signature: String? = null,
            body: ByteArray = ByteArray(0),
        ): ByteArray {
            val w = DbusWriter()
            w.writeByte('l'.code)
            w.writeByte(type)
            w.writeByte(flags)
            w.writeByte(1) // protocol version
            w.writeUint32(body.size)
            w.writeUint32(serial)
            w.writeArray(elementAlign = 8) {
                if (path != null) {
                    writeStruct {
                        writeByte(FIELD_PATH)
                        writeVariant("o") { writeObjectPath(path) }
                    }
                }
                if (iface != null) {
                    writeStruct {
                        writeByte(FIELD_INTERFACE)
                        writeVariant("s") { writeString(iface) }
                    }
                }
                if (member != null) {
                    writeStruct {
                        writeByte(FIELD_MEMBER)
                        writeVariant("s") { writeString(member) }
                    }
                }
                if (errorName != null) {
                    writeStruct {
                        writeByte(FIELD_ERROR_NAME)
                        writeVariant("s") { writeString(errorName) }
                    }
                }
                if (replySerial != null) {
                    writeStruct {
                        writeByte(FIELD_REPLY_SERIAL)
                        writeVariant("u") { writeUint32(replySerial) }
                    }
                }
                if (destination != null) {
                    writeStruct {
                        writeByte(FIELD_DESTINATION)
                        writeVariant("s") { writeString(destination) }
                    }
                }
                if (!signature.isNullOrEmpty()) {
                    writeStruct {
                        writeByte(FIELD_SIGNATURE)
                        writeVariant("g") { writeSignature(signature) }
                    }
                }
            }
            w.align(8)
            if (body.isNotEmpty()) {
                w.writeRaw(body)
            }
            return w.toByteArray()
        }

        fun decode(raw: ByteArray): DbusMessage {
            if (raw.size < 16) throw IOException("D-Bus message too short: ${raw.size}")

            val littleEndian = when (raw[0].toInt().toChar()) {
                'l' -> true
                'B' -> false
                else -> throw IOException("Invalid D-Bus endian byte: ${raw[0]}")
            }
            val type = raw[1].toInt() and 0xFF
            val flags = raw[2].toInt() and 0xFF
            val r = DbusReader(raw, littleEndian, initialPos = 4)
            val bodyLen = r.readUint32()
            val serial = r.readUint32()
            val fieldsLen = r.readUint32()
            if (bodyLen < 0 || fieldsLen < 0) {
                throw IOException("Negative D-Bus length: bodyLen=$bodyLen fieldsLen=$fieldsLen")
            }
            val fieldsEnd = r.pos + fieldsLen
            if (fieldsEnd < r.pos || fieldsEnd > raw.size) throw IOException("Truncated D-Bus header fields")

            var path: String? = null
            var iface: String? = null
            var member: String? = null
            var errorName: String? = null
            var replySerial: Int? = null
            var destination: String? = null
            var sender: String? = null
            var signature: String? = null

            while (r.pos < fieldsEnd) {
                r.align(8)
                if (r.pos >= fieldsEnd) break
                val code = r.readByte()
                val sig = r.readSignature()
                when (code) {
                    FIELD_PATH -> path = r.readString()
                    FIELD_INTERFACE -> iface = r.readString()
                    FIELD_MEMBER -> member = r.readString()
                    FIELD_ERROR_NAME -> errorName = r.readString()
                    FIELD_REPLY_SERIAL -> replySerial = r.readUint32()
                    FIELD_DESTINATION -> destination = r.readString()
                    FIELD_SENDER -> sender = r.readString()
                    FIELD_SIGNATURE -> signature = r.readSignature()
                    else -> r.skipValue(sig)
                }
            }
            r.align(8)
            val bodyStart = r.pos
            val body = if (bodyLen > 0 && bodyStart + bodyLen <= raw.size) {
                raw.copyOfRange(bodyStart, bodyStart + bodyLen)
            } else {
                ByteArray(0)
            }
            return DbusMessage(
                type = type,
                flags = flags,
                serial = serial,
                path = path,
                iface = iface,
                member = member,
                errorName = errorName,
                replySerial = replySerial,
                destination = destination,
                sender = sender,
                signature = signature,
                body = body,
                littleEndian = littleEndian,
            )
        }
    }
}

/**
 * Pure-Kotlin MPRIS2 controller for Linux D-Bus.
 * Exposes playback controls to system media keys, playerctl, and desktop environments.
 */
internal class MprisMediaController(
    private val callbacks: MprisCallbacks,
    private val busNamePrefix: String = "org.mpris.MediaPlayer2.yawave",
    private val socketPath: Path? = parseDbusSessionUnixPath(),
    private val dispatch: (() -> Unit) -> Unit = { it() },
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val serialCounter = AtomicInteger(1)
    private val metadataRef = AtomicReference<PlatformMediaMetadata?>(null)
    private val writeLock = Any()

    @Volatile
    private var channel: SocketChannel? = null

    @Volatile
    private var readerThread: Thread? = null

    @Volatile
    var ownedBusName: String? = null
        private set

    private data class SignificantSnapshot(
        val trackId: String?,
        val title: String?,
        val artists: List<String>,
        val album: String?,
        val coverUrl: String?,
        val durationMs: Long,
        val isPlaying: Boolean,
        val canGoNext: Boolean,
        val canGoPrevious: Boolean,
    )

    private val snapshotLock = Any()
    private var lastSnapshot: SignificantSnapshot? = null

    fun start(): Boolean {
        val path = socketPath ?: return false
        if (!Files.exists(path)) return false
        return runCatching {
            val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
            ch.connect(UnixDomainSocketAddress.of(path))
            if (!performSaslAuth(ch)) {
                ch.close()
                return false
            }
            channel = ch
            // D-Bus Hello
            val helloSerial = nextSerial()
            writeMessage(
                ch,
                DbusMessage.encode(
                    type = DbusMessage.TYPE_METHOD_CALL,
                    serial = helloSerial,
                    path = "/org/freedesktop/DBus",
                    iface = "org.freedesktop.DBus",
                    member = "Hello",
                    destination = "org.freedesktop.DBus",
                ),
            )
            // Wait for Hello reply before RequestName
            awaitReply(ch, helloSerial)

            // Request primary or instance-unique MPRIS bus name
            val acquired = requestBusName(ch, busNamePrefix)
                ?: requestBusName(ch, "$busNamePrefix.instance${ProcessHandle.current().pid()}")
            if (acquired == null) {
                ch.close()
                channel = null
                return false
            }
            ownedBusName = acquired

            val t = Thread({ readLoop(ch) }, "yawave-mpris-dbus").apply {
                isDaemon = true
                start()
            }
            readerThread = t
            true
        }.getOrElse {
            close()
            false
        }
    }

    fun updatePositionSnapshot(metadata: PlatformMediaMetadata?) {
        metadataRef.set(metadata)
    }

    fun updateMetadata(metadata: PlatformMediaMetadata?) {
        metadataRef.set(metadata)
        val ch = channel ?: return
        if (closed.get() || !ch.isOpen) return
        val snap = SignificantSnapshot(
            trackId = metadata?.trackId,
            title = metadata?.title,
            artists = metadata?.artists.orEmpty(),
            album = metadata?.album,
            coverUrl = metadata?.coverUrl,
            durationMs = metadata?.durationMs ?: 0L,
            isPlaying = metadata?.isPlaying ?: false,
            canGoNext = metadata?.canGoNext ?: false,
            canGoPrevious = metadata?.canGoPrevious ?: false,
        )
        synchronized(snapshotLock) {
            if (snap == lastSnapshot) return
            try {
                emitPropertiesChanged(ch, metadata)
                lastSnapshot = snap
            } catch (_: Throwable) {
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            channel?.close()
        } catch (_: Throwable) {
        }
        channel = null
        readerThread?.interrupt()
        readerThread = null
    }

    private fun nextSerial(): Int = serialCounter.getAndIncrement()

    private fun performSaslAuth(ch: SocketChannel): Boolean {
        val uidHex = resolveCurrentUidHex()
        val authCmd = if (uidHex != null) "\u0000AUTH EXTERNAL $uidHex\r\n" else "\u0000AUTH EXTERNAL \r\n"
        writeAll(ch, authCmd.toByteArray(StandardCharsets.US_ASCII))
        val response = readAsciiLine(ch) ?: return false
        if (!response.startsWith("OK ")) return false
        writeAll(ch, "BEGIN\r\n".toByteArray(StandardCharsets.US_ASCII))
        return true
    }

    private fun resolveCurrentUidHex(): String? = runCatching {
        val uid = Files.getAttribute(Path.of("/proc/self"), "unix:uid")?.toString() ?: return null
        uid.toByteArray(StandardCharsets.US_ASCII).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun readAsciiLine(ch: SocketChannel): String? {
        val out = ByteArrayOutputStream(64)
        val one = ByteBuffer.allocate(1)
        var prev = -1
        while (out.size() < 4096) {
            one.clear()
            val n = ch.read(one)
            if (n <= 0) return null
            val b = one.get(0).toInt() and 0xFF
            if (prev == '\r'.code && b == '\n'.code) {
                val arr = out.toByteArray()
                return String(arr, 0, arr.size - 1, StandardCharsets.US_ASCII)
            }
            out.write(b)
            prev = b
        }
        return null
    }

    private fun requestBusName(ch: SocketChannel, name: String): String? {
        val body = DbusWriter().apply {
            writeString(name)
            writeUint32(0) // flags
        }.toByteArray()
        val serial = nextSerial()
        writeMessage(
            ch,
            DbusMessage.encode(
                type = DbusMessage.TYPE_METHOD_CALL,
                serial = serial,
                path = "/org/freedesktop/DBus",
                iface = "org.freedesktop.DBus",
                member = "RequestName",
                destination = "org.freedesktop.DBus",
                signature = "su",
                body = body,
            ),
        )
        val reply = awaitReply(ch, serial) ?: return null
        if (reply.type != DbusMessage.TYPE_METHOD_RETURN || reply.body.size < 4) return null
        val code = DbusReader(reply.body, reply.littleEndian).readUint32()
        // 1 = PRIMARY_OWNER, 4 = ALREADY_OWNER
        return if (code == 1 || code == 4) name else null
    }

    private fun awaitReply(ch: SocketChannel, expectedSerial: Int): DbusMessage? {
        repeat(64) {
            val msg = readMessage(ch) ?: return null
            if ((msg.type == DbusMessage.TYPE_METHOD_RETURN || msg.type == DbusMessage.TYPE_ERROR) &&
                msg.replySerial == expectedSerial
            ) {
                return msg
            }
            if (msg.type == DbusMessage.TYPE_METHOD_CALL) {
                handleMethodCall(ch, msg)
            }
        }
        return null
    }

    private fun readLoop(ch: SocketChannel) {
        while (!closed.get() && ch.isOpen) {
            val msg = try {
                readMessage(ch)
            } catch (_: Exception) {
                break
            } ?: break
            if (msg.type == DbusMessage.TYPE_METHOD_CALL) {
                try {
                    handleMethodCall(ch, msg)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun readMessage(ch: SocketChannel): DbusMessage? {
        val header = ByteArray(16)
        if (!readExact(ch, header)) return null

        val littleEndian = when (header[0].toInt().toChar()) {
            'l' -> true
            'B' -> false
            else -> throw IOException("Invalid D-Bus endian byte: ${header[0]}")
        }
        val r = DbusReader(header, littleEndian, initialPos = 4)
        val bodyLen = r.readUint32()
        r.readUint32() // serial
        val fieldsLen = r.readUint32()
        if (bodyLen < 0 || fieldsLen < 0) {
            throw IOException("Negative D-Bus message length: bodyLen=$bodyLen fieldsLen=$fieldsLen")
        }
        val headerEnd = 16L + fieldsLen.toLong()
        val pad = ((8L - (headerEnd % 8L)) % 8L)
        val remainingLong = fieldsLen.toLong() + pad + bodyLen.toLong()
        if (remainingLong < 0L || remainingLong > 16L * 1024L * 1024L) {
            throw IOException("Invalid D-Bus message length: $remainingLong")
        }
        val remaining = remainingLong.toInt()
        val full = ByteArray(16 + remaining)
        System.arraycopy(header, 0, full, 0, 16)
        if (remaining > 0 && !readExact(ch, full, 16, remaining)) return null
        return DbusMessage.decode(full)
    }

    private fun readExact(ch: SocketChannel, dst: ByteArray, offset: Int = 0, len: Int = dst.size): Boolean {
        val bb = ByteBuffer.wrap(dst, offset, len)
        while (bb.hasRemaining()) {
            val n = ch.read(bb)
            if (n < 0) return false
        }
        return true
    }

    private fun writeAll(ch: SocketChannel, bytes: ByteArray) {
        val bb = ByteBuffer.wrap(bytes)
        while (bb.hasRemaining()) {
            ch.write(bb)
        }
    }

    private fun writeMessage(ch: SocketChannel, bytes: ByteArray) {
        synchronized(writeLock) {
            if (!closed.get() && ch.isOpen) {
                writeAll(ch, bytes)
            }
        }
    }

    private fun handleMethodCall(ch: SocketChannel, msg: DbusMessage) {
        val expectsReply = (msg.flags and DbusMessage.FLAG_NO_REPLY_EXPECTED) == 0
        val member = msg.member.orEmpty()
        val iface = msg.iface.orEmpty()

        when {
            iface == "org.freedesktop.DBus.Peer" && member == "Ping" -> {
                if (expectsReply) sendReturn(ch, msg)
            }
            iface == "org.freedesktop.DBus.Introspectable" && member == "Introspect" -> {
                val body = DbusWriter().apply { writeString(MPRIS_INTROSPECTION_XML) }.toByteArray()
                if (expectsReply) sendReturn(ch, msg, signature = "s", body = body)
            }
            iface == "org.freedesktop.DBus.Properties" && member == "GetAll" -> {
                val targetIface = runCatching {
                    DbusReader(msg.body, msg.littleEndian).readString()
                }.getOrDefault("")
                val body = encodePropertiesDict(targetIface, metadataRef.get())
                if (expectsReply) sendReturn(ch, msg, signature = "a{sv}", body = body)
            }
            iface == "org.freedesktop.DBus.Properties" && member == "Get" -> {
                val reader = DbusReader(msg.body, msg.littleEndian)
                val targetIface = runCatching { reader.readString() }.getOrDefault("")
                val propName = runCatching { reader.readString() }.getOrDefault("")
                val encoded = encodeSinglePropertyVariant(targetIface, propName, metadataRef.get())
                if (expectsReply) {
                    if (encoded != null) {
                        sendReturn(ch, msg, signature = "v", body = encoded)
                    } else {
                        sendError(ch, msg, "org.freedesktop.DBus.Error.UnknownProperty", "Unknown property $targetIface.$propName")
                    }
                }
            }
            iface == "org.freedesktop.DBus.Properties" && member == "Set" -> {
                if (expectsReply) sendReturn(ch, msg)
            }
            iface == "org.mpris.MediaPlayer2" && (member == "Raise" || member == "Quit") -> {
                if (expectsReply) sendReturn(ch, msg)
            }
            iface == "org.mpris.MediaPlayer2.Player" -> {
                val handled = when (member) {
                    "Play" -> {
                        dispatch(callbacks.onPlay)
                        true
                    }
                    "Pause" -> {
                        dispatch(callbacks.onPause)
                        true
                    }
                    "PlayPause" -> {
                        dispatch(callbacks.onPlayPause)
                        true
                    }
                    "Stop" -> {
                        dispatch(callbacks.onStop)
                        true
                    }
                    "Next" -> {
                        dispatch(callbacks.onNext)
                        true
                    }
                    "Previous" -> {
                        dispatch(callbacks.onPrevious)
                        true
                    }
                    else -> false
                }
                if (expectsReply) {
                    if (handled) {
                        sendReturn(ch, msg)
                    } else {
                        sendError(ch, msg, "org.freedesktop.DBus.Error.UnknownMethod", "Unknown method $iface.$member")
                    }
                }
            }
            else -> {
                if (expectsReply) {
                    sendError(ch, msg, "org.freedesktop.DBus.Error.UnknownMethod", "Unknown method $iface.$member")
                }
            }
        }
    }

    private fun sendReturn(
        ch: SocketChannel,
        req: DbusMessage,
        signature: String? = null,
        body: ByteArray = ByteArray(0),
    ) {
        writeMessage(
            ch,
            DbusMessage.encode(
                type = DbusMessage.TYPE_METHOD_RETURN,
                serial = nextSerial(),
                replySerial = req.serial,
                destination = req.sender,
                signature = signature,
                body = body,
            ),
        )
    }

    private fun sendError(
        ch: SocketChannel,
        req: DbusMessage,
        errorName: String,
        message: String,
    ) {
        val body = DbusWriter().apply { writeString(message) }.toByteArray()
        writeMessage(
            ch,
            DbusMessage.encode(
                type = DbusMessage.TYPE_ERROR,
                serial = nextSerial(),
                errorName = errorName,
                replySerial = req.serial,
                destination = req.sender,
                signature = "s",
                body = body,
            ),
        )
    }

    private fun emitPropertiesChanged(ch: SocketChannel, meta: PlatformMediaMetadata?) {
        val body = DbusWriter().apply {
            writeString("org.mpris.MediaPlayer2.Player")
            writePlayerPropertiesArray(meta)
            // invalidated_properties: as (empty)
            writeArray(elementAlign = 4) {}
        }.toByteArray()
        writeMessage(
            ch,
            DbusMessage.encode(
                type = DbusMessage.TYPE_SIGNAL,
                serial = nextSerial(),
                path = MPRIS_OBJECT_PATH,
                iface = "org.freedesktop.DBus.Properties",
                member = "PropertiesChanged",
                signature = "sa{sv}as",
                body = body,
            ),
        )
    }

    private fun encodePropertiesDict(iface: String, meta: PlatformMediaMetadata?): ByteArray {
        val w = DbusWriter()
        when (iface) {
            "org.mpris.MediaPlayer2" -> w.writeRootPropertiesArray()
            "org.mpris.MediaPlayer2.Player" -> w.writePlayerPropertiesArray(meta)
            "" -> w.writeArray(elementAlign = 8) {
                writeRootPropertyEntries()
                writePlayerPropertyEntries(meta)
            }
            else -> w.writeArray(elementAlign = 8) {}
        }
        return w.toByteArray()
    }

    private fun encodeSinglePropertyVariant(
        iface: String,
        prop: String,
        meta: PlatformMediaMetadata?,
    ): ByteArray? {
        val w = DbusWriter()
        when (iface) {
            "org.mpris.MediaPlayer2" -> when (prop) {
                "CanQuit" -> w.writeVariant("b") { writeBoolean(false) }
                "CanRaise" -> w.writeVariant("b") { writeBoolean(false) }
                "HasTrackList" -> w.writeVariant("b") { writeBoolean(false) }
                "Identity" -> w.writeVariant("s") { writeString("YaWave") }
                "DesktopEntry" -> w.writeVariant("s") { writeString("yawave") }
                "SupportedUriSchemes", "SupportedMimeTypes" -> w.writeVariant("as") {
                    writeArray(elementAlign = 4) {}
                }
                else -> return null
            }
            "org.mpris.MediaPlayer2.Player" -> when (prop) {
                "PlaybackStatus" -> w.writeVariant("s") { writeString(playbackStatusString(meta)) }
                "LoopStatus" -> w.writeVariant("s") { writeString("None") }
                "Rate" -> w.writeVariant("d") { writeDouble(1.0) }
                "Shuffle" -> w.writeVariant("b") { writeBoolean(false) }
                "Metadata" -> w.writeVariant("a{sv}") { writeTrackMetadataArray(meta) }
                "Volume" -> w.writeVariant("d") { writeDouble(1.0) }
                "Position" -> w.writeVariant("x") { writeInt64((meta?.positionMs ?: 0L) * 1000L) }
                "MinimumRate" -> w.writeVariant("d") { writeDouble(1.0) }
                "MaximumRate" -> w.writeVariant("d") { writeDouble(1.0) }
                "CanGoNext" -> w.writeVariant("b") { writeBoolean(meta?.canGoNext ?: false) }
                "CanGoPrevious" -> w.writeVariant("b") { writeBoolean(meta?.canGoPrevious ?: false) }
                "CanPlay" -> w.writeVariant("b") { writeBoolean(true) }
                "CanPause" -> w.writeVariant("b") { writeBoolean(true) }
                "CanSeek" -> w.writeVariant("b") { writeBoolean(false) }
                "CanControl" -> w.writeVariant("b") { writeBoolean(true) }
                else -> return null
            }
            else -> return null
        }
        return w.toByteArray()
    }

    private fun playbackStatusString(meta: PlatformMediaMetadata?): String = when {
        meta == null -> "Stopped"
        meta.isPlaying -> "Playing"
        else -> "Paused"
    }

    private fun DbusWriter.writeRootPropertiesArray() {
        writeArray(elementAlign = 8) {
            writeRootPropertyEntries()
        }
    }

    private fun DbusWriter.writeRootPropertyEntries() {
        writeDictEntry { writeString("CanQuit"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("CanRaise"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("HasTrackList"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("Identity"); writeVariant("s") { writeString("YaWave") } }
        writeDictEntry { writeString("DesktopEntry"); writeVariant("s") { writeString("yawave") } }
        writeDictEntry { writeString("SupportedUriSchemes"); writeVariant("as") { writeArray(4) {} } }
        writeDictEntry { writeString("SupportedMimeTypes"); writeVariant("as") { writeArray(4) {} } }
    }

    private fun DbusWriter.writePlayerPropertiesArray(meta: PlatformMediaMetadata?) {
        writeArray(elementAlign = 8) {
            writePlayerPropertyEntries(meta)
        }
    }

    private fun DbusWriter.writePlayerPropertyEntries(meta: PlatformMediaMetadata?) {
        writeDictEntry { writeString("PlaybackStatus"); writeVariant("s") { writeString(playbackStatusString(meta)) } }
        writeDictEntry { writeString("LoopStatus"); writeVariant("s") { writeString("None") } }
        writeDictEntry { writeString("Rate"); writeVariant("d") { writeDouble(1.0) } }
        writeDictEntry { writeString("Shuffle"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("Metadata"); writeVariant("a{sv}") { writeTrackMetadataArray(meta) } }
        writeDictEntry { writeString("Volume"); writeVariant("d") { writeDouble(1.0) } }
        writeDictEntry { writeString("Position"); writeVariant("x") { writeInt64((meta?.positionMs ?: 0L) * 1000L) } }
        writeDictEntry { writeString("MinimumRate"); writeVariant("d") { writeDouble(1.0) } }
        writeDictEntry { writeString("MaximumRate"); writeVariant("d") { writeDouble(1.0) } }
        writeDictEntry { writeString("CanGoNext"); writeVariant("b") { writeBoolean(meta?.canGoNext ?: false) } }
        writeDictEntry { writeString("CanGoPrevious"); writeVariant("b") { writeBoolean(meta?.canGoPrevious ?: false) } }
        writeDictEntry { writeString("CanPlay"); writeVariant("b") { writeBoolean(true) } }
        writeDictEntry { writeString("CanPause"); writeVariant("b") { writeBoolean(true) } }
        writeDictEntry { writeString("CanSeek"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("CanControl"); writeVariant("b") { writeBoolean(true) } }
    }

    private fun DbusWriter.writeTrackMetadataArray(meta: PlatformMediaMetadata?) {
        writeArray(elementAlign = 8) {
            if (meta == null) return@writeArray
            writeDictEntry {
                writeString("mpris:trackid")
                writeVariant("o") { writeObjectPath(sanitizeMprisTrackPath(meta.trackId)) }
            }
            if (meta.durationMs > 0L) {
                writeDictEntry {
                    writeString("mpris:length")
                    writeVariant("x") { writeInt64(meta.durationMs * 1000L) }
                }
            }
            writeDictEntry {
                writeString("xesam:title")
                writeVariant("s") { writeString(meta.title) }
            }
            if (meta.artists.isNotEmpty()) {
                writeDictEntry {
                    writeString("xesam:artist")
                    writeVariant("as") {
                        writeArray(elementAlign = 4) {
                            meta.artists.forEach { writeString(it) }
                        }
                    }
                }
            }
            if (meta.album.isNotBlank()) {
                writeDictEntry {
                    writeString("xesam:album")
                    writeVariant("s") { writeString(meta.album) }
                }
            }
            val coverUrl = meta.coverUrl
            if (!coverUrl.isNullOrBlank()) {
                writeDictEntry {
                    writeString("mpris:artUrl")
                    writeVariant("s") { writeString(coverUrl) }
                }
            }
        }
    }

    companion object {
        private const val MPRIS_OBJECT_PATH = "/org/mpris/MediaPlayer2"

        private val MPRIS_INTROSPECTION_XML = """
            <!DOCTYPE node PUBLIC "-//freedesktop//DTD D-BUS Object Introspection 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/introspect.dtd">
            <node name="/org/mpris/MediaPlayer2">
              <interface name="org.freedesktop.DBus.Introspectable">
                <method name="Introspect">
                  <arg name="xml_data" type="s" direction="out"/>
                </method>
              </interface>
              <interface name="org.freedesktop.DBus.Peer">
                <method name="Ping"/>
              </interface>
              <interface name="org.freedesktop.DBus.Properties">
                <method name="Get">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="property_name" type="s" direction="in"/>
                  <arg name="value" type="v" direction="out"/>
                </method>
                <method name="GetAll">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="properties" type="a{sv}" direction="out"/>
                </method>
                <method name="Set">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="property_name" type="s" direction="in"/>
                  <arg name="value" type="v" direction="in"/>
                </method>
                <signal name="PropertiesChanged">
                  <arg name="interface_name" type="s"/>
                  <arg name="changed_properties" type="a{sv}"/>
                  <arg name="invalidated_properties" type="as"/>
                </signal>
              </interface>
              <interface name="org.mpris.MediaPlayer2">
                <method name="Raise"/>
                <method name="Quit"/>
                <property name="CanQuit" type="b" access="read"/>
                <property name="CanRaise" type="b" access="read"/>
                <property name="HasTrackList" type="b" access="read"/>
                <property name="Identity" type="s" access="read"/>
                <property name="DesktopEntry" type="s" access="read"/>
                <property name="SupportedUriSchemes" type="as" access="read"/>
                <property name="SupportedMimeTypes" type="as" access="read"/>
              </interface>
              <interface name="org.mpris.MediaPlayer2.Player">
                <method name="Next"/>
                <method name="Previous"/>
                <method name="Pause"/>
                <method name="PlayPause"/>
                <method name="Stop"/>
                <method name="Play"/>
                <property name="PlaybackStatus" type="s" access="read"/>
                <property name="LoopStatus" type="s" access="read"/>
                <property name="Rate" type="d" access="read"/>
                <property name="Shuffle" type="b" access="read"/>
                <property name="Metadata" type="a{sv}" access="read"/>
                <property name="Volume" type="d" access="read"/>
                <property name="Position" type="x" access="read"/>
                <property name="MinimumRate" type="d" access="read"/>
                <property name="MaximumRate" type="d" access="read"/>
                <property name="CanGoNext" type="b" access="read"/>
                <property name="CanGoPrevious" type="b" access="read"/>
                <property name="CanPlay" type="b" access="read"/>
                <property name="CanPause" type="b" access="read"/>
                <property name="CanSeek" type="b" access="read"/>
                <property name="CanControl" type="b" access="read"/>
              </interface>
            </node>
        """.trimIndent()
    }
}
