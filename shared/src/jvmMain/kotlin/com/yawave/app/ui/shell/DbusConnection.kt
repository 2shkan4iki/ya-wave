package com.yawave.app.ui.shell

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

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

    fun readBoolean(): Boolean = readUint32() != 0

    fun readInt64(): Long {
        align(8)
        if (pos + 8 > data.size) throw EOFException("Unexpected end of D-Bus message")
        var result = 0L
        if (littleEndian) {
            for (shift in 0..56 step 8) {
                result = result or ((data[pos++].toLong() and 0xFFL) shl shift)
            }
        } else {
            for (shift in 56 downTo 0 step 8) {
                result = result or ((data[pos++].toLong() and 0xFFL) shl shift)
            }
        }
        return result
    }

    fun readDouble(): Double = java.lang.Double.longBitsToDouble(readInt64())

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
        const val FLAG_NO_AUTO_START = 2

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

internal data class DbusReply(val signature: String = "", val body: ByteArray = byteArrayOf())

/** A single-reader session bus connection. Closing the socket also stops a blocked read. */
internal class DbusConnection : AutoCloseable {
    private val serialCounter = AtomicInteger(1)
    private val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
    private val writeLock = Any()

    fun connect(path: Path) {
        channel.connect(UnixDomainSocketAddress.of(path))
        check(performSaslAuth(channel)) { "Session bus authentication failed" }
        val hello = call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello")
        check(awaitReply(hello)?.type == DbusMessage.TYPE_METHOD_RETURN) { "Session bus Hello failed" }
    }

    override fun close() = channel.close()

    fun call(
        destination: String,
        path: String,
        iface: String,
        member: String,
        signature: String? = null,
        flags: Int = 0,
        body: DbusWriter.() -> Unit = {},
    ): Int {
        val serial = nextSerial()
        writeMessage(DbusMessage.encode(
            type = DbusMessage.TYPE_METHOD_CALL, serial = serial, flags = flags, path = path, iface = iface,
            member = member, destination = destination, signature = signature,
            body = DbusWriter().apply(body).toByteArray(),
        ))
        return serial
    }

    fun signal(path: String, iface: String, member: String, signature: String? = null, body: DbusWriter.() -> Unit = {}) {
        writeMessage(DbusMessage.encode(
            type = DbusMessage.TYPE_SIGNAL, serial = nextSerial(), path = path,
            iface = iface, member = member, signature = signature, body = DbusWriter().apply(body).toByteArray(),
        ))
    }

    fun awaitReply(expectedSerial: Int, onCall: (DbusMessage) -> Unit = {}): DbusMessage? {
        repeat(64) {
            val msg = readMessage() ?: return null
            if ((msg.type == DbusMessage.TYPE_METHOD_RETURN || msg.type == DbusMessage.TYPE_ERROR) &&
                msg.replySerial == expectedSerial
            ) return msg
            if (msg.type == DbusMessage.TYPE_METHOD_CALL) onCall(msg)
        }
        return null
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

    fun readMessage(): DbusMessage? {
        val ch = channel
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

    private fun writeMessage(bytes: ByteArray) {
        synchronized(writeLock) { writeAll(channel, bytes) }
    }

    fun sendReturn(
        req: DbusMessage,
        signature: String? = null,
        body: ByteArray = ByteArray(0),
    ) {
        writeMessage(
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

    fun sendError(
        req: DbusMessage,
        errorName: String,
        message: String,
    ) {
        val body = DbusWriter().apply { writeString(message) }.toByteArray()
        writeMessage(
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
}
