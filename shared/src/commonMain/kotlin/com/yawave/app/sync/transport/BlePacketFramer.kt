package com.yawave.app.sync.transport

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Length-prefixed GATT frame encoder/chunker and per-peer reassembly buffer.
 *
 * Wire format: `[lenHi, lenLo, payload...]` (2-byte big-endian unsigned length).
 */
@OptIn(ExperimentalAtomicApi::class)
class BlePacketFramer(
    private val maxFrameBytes: Int = MAX_FRAME_SIZE_BYTES,
) {
    init {
        require(maxFrameBytes in 1..MAX_PROTOCOL_FRAME_BYTES) {
            "maxFrameBytes must be in 1..$MAX_PROTOCOL_FRAME_BYTES, got $maxFrameBytes"
        }
    }

    private class PeerBuffer {
        var data: ByteArray = ByteArray(256)
        var size: Int = 0

        fun append(chunk: ByteArray) {
            if (chunk.isEmpty()) return
            val needed = size + chunk.size
            if (needed > data.size) {
                var newCap = data.size.coerceAtLeast(256)
                while (newCap < needed) {
                    newCap *= 2
                }
                data = data.copyOf(newCap)
            }
            chunk.copyInto(destination = data, destinationOffset = size)
            size = needed
        }

        fun consume(count: Int) {
            if (count <= 0) return
            if (count >= size) {
                size = 0
                return
            }
            data.copyInto(destination = data, destinationOffset = 0, startIndex = count, endIndex = size)
            size -= count
        }

        fun clear() {
            size = 0
        }
    }

    private val lock = AtomicBoolean(false)
    private val peerBuffers = LinkedHashMap<String, PeerBuffer>()

    fun encodeFrame(payload: ByteArray): ByteArray =
        encodeFrame(payload = payload, maxFrameBytes = maxFrameBytes)

    fun chunk(frame: ByteArray, maxChunkSize: Int = DEFAULT_MAX_CHUNK_SIZE): List<ByteArray> =
        Companion.chunk(frame = frame, maxChunkSize = maxChunkSize)

    fun encodeAndChunk(payload: ByteArray, maxChunkSize: Int = DEFAULT_MAX_CHUNK_SIZE): List<ByteArray> =
        chunk(encodeFrame(payload), maxChunkSize)

    /**
     * Feeds a raw GATT [chunk] received from [peerId] and returns zero or more complete payloads.
     *
     * If a frame header declares a length greater than [maxFrameBytes], the peer's buffer is cleared
     * to prevent unbounded memory growth from malformed traffic.
     */
    fun feed(peerId: String, chunk: ByteArray): List<ByteArray> {
        if (chunk.isEmpty()) return emptyList()
        return withSpinLock {
            val buffer = peerBuffers.getOrPut(peerId) { PeerBuffer() }
            if (buffer.size == 0 && chunk.size > maxFrameBytes + HEADER_SIZE_BYTES) {
                val declaredLen = readHeaderLength(chunk, 0)
                if (declaredLen > maxFrameBytes) {
                    buffer.clear()
                    return@withSpinLock emptyList()
                }
            }
            buffer.append(chunk)

            val frames = ArrayList<ByteArray>(1)
            while (buffer.size >= HEADER_SIZE_BYTES) {
                val frameLen = readHeaderLength(buffer.data, 0)
                if (frameLen > maxFrameBytes) {
                    buffer.clear()
                    break
                }
                val totalLen = HEADER_SIZE_BYTES + frameLen
                if (buffer.size < totalLen) {
                    break
                }
                val payload = buffer.data.copyOfRange(HEADER_SIZE_BYTES, totalLen)
                buffer.consume(totalLen)
                frames.add(payload)
            }
            if (buffer.size == 0 && peerBuffers.size > MAX_TRACKED_PEERS) {
                peerBuffers.remove(peerId)
            }
            frames
        }
    }

    fun clearPeer(peerId: String) {
        withSpinLock {
            peerBuffers.remove(peerId)
        }
    }

    fun clear() {
        withSpinLock {
            peerBuffers.clear()
        }
    }

    private inline fun <T> withSpinLock(block: () -> T): T {
        while (!lock.compareAndSet(expectedValue = false, newValue = true)) {
            // Short critical section for in-memory buffer copy.
        }
        return try {
            block()
        } finally {
            lock.store(false)
        }
    }

    companion object {
        const val HEADER_SIZE_BYTES: Int = 2
        const val DEFAULT_MAX_CHUNK_SIZE: Int = 160
        const val MAX_FRAME_SIZE_BYTES: Int = 16 * 1024
        private const val MAX_PROTOCOL_FRAME_BYTES: Int = 65_535
        private const val MAX_TRACKED_PEERS: Int = 64

        fun encodeFrame(
            payload: ByteArray,
            maxFrameBytes: Int = MAX_FRAME_SIZE_BYTES,
        ): ByteArray {
            require(payload.size <= maxFrameBytes) {
                "BLE payload size ${payload.size} exceeds maxFrameBytes $maxFrameBytes"
            }
            val frame = ByteArray(HEADER_SIZE_BYTES + payload.size)
            frame[0] = ((payload.size ushr 8) and 0xFF).toByte()
            frame[1] = (payload.size and 0xFF).toByte()
            payload.copyInto(destination = frame, destinationOffset = HEADER_SIZE_BYTES)
            return frame
        }

        fun chunk(
            frame: ByteArray,
            maxChunkSize: Int = DEFAULT_MAX_CHUNK_SIZE,
        ): List<ByteArray> {
            require(maxChunkSize > 0) { "maxChunkSize must be positive, got $maxChunkSize" }
            if (frame.isEmpty()) return emptyList()
            if (frame.size <= maxChunkSize) return listOf(frame.copyOf())

            val count = (frame.size + maxChunkSize - 1) / maxChunkSize
            val chunks = ArrayList<ByteArray>(count)
            var offset = 0
            while (offset < frame.size) {
                val end = (offset + maxChunkSize).coerceAtMost(frame.size)
                chunks.add(frame.copyOfRange(offset, end))
                offset = end
            }
            return chunks
        }

        private fun readHeaderLength(bytes: ByteArray, offset: Int): Int {
            val hi = bytes[offset].toInt() and 0xFF
            val lo = bytes[offset + 1].toInt() and 0xFF
            return (hi shl 8) or lo
        }
    }
}
