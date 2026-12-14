package com.yawave.app.sync.host

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

private const val STREAM_CHUNK_SIZE = 32 * 1024

@OptIn(ExperimentalAtomicApi::class)
private class AndroidLocalAudioFileSource(
    private val file: File,
    override val fileSizeBytes: Long,
    override val contentType: String,
) : LocalAudioFileSource {
    private val closed = AtomicBoolean(false)
    private val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun openChannel(startOffset: Long, endInclusive: Long): ByteReadChannel {
        if (closed.load() || fileSizeBytes <= 0L || startOffset > endInclusive || startOffset >= fileSizeBytes) {
            return ByteReadChannel.Empty
        }
        val clampedStart = startOffset.coerceAtLeast(0L)
        val clampedEnd = endInclusive.coerceAtMost(fileSizeBytes - 1L)
        if (clampedStart > clampedEnd) return ByteReadChannel.Empty

        return streamScope.writer(autoFlush = false) {
            val raf = RandomAccessFile(file, "r")
            try {
                val fileChannel = raf.channel
                var position = clampedStart
                var remaining = clampedEnd - clampedStart + 1L
                val buffer = ByteArray(STREAM_CHUNK_SIZE)
                while (remaining > 0L && !closed.load()) {
                    val toRead = minOf(STREAM_CHUNK_SIZE.toLong(), remaining).toInt()
                    val byteBuffer = ByteBuffer.wrap(buffer, 0, toRead)
                    val read = fileChannel.read(byteBuffer, position)
                    if (read <= 0) break
                    channel.writeFully(buffer, 0, read)
                    position += read
                    remaining -= read
                }
            } finally {
                runCatching { raf.close() }
            }
        }.channel
    }

    override fun close() {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            streamScope.cancel()
        }
    }
}

actual fun openLocalAudioFileSource(filePath: String, contentType: String): LocalAudioFileSource {
    val file = File(filePath)
    require(file.isFile) { "Audio file does not exist: $filePath" }
    return AndroidLocalAudioFileSource(
        file = file,
        fileSizeBytes = file.length(),
        contentType = contentType,
    )
}
