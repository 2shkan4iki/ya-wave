@file:OptIn(
    kotlinx.cinterop.BetaInteropApi::class,
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class,
)

package com.yawave.app.sync.host

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlin.concurrent.atomics.AtomicBoolean
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.readDataOfLength
import platform.Foundation.seekToFileOffset
import platform.posix.memcpy

private const val STREAM_CHUNK_SIZE = 32 * 1024

private class IosLocalAudioFileSource(
    private val filePath: String,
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
            val handle = NSFileHandle.fileHandleForReadingAtPath(filePath)
                ?: error("Cannot open audio file for reading: $filePath")
            try {
                handle.seekToFileOffset(clampedStart.toULong())
                var remaining = clampedEnd - clampedStart + 1L
                while (remaining > 0L && !closed.load()) {
                    val toRead = minOf(STREAM_CHUNK_SIZE.toLong(), remaining).toULong()
                    val chunk: ByteArray = autoreleasepool {
                        val data = handle.readDataOfLength(toRead)
                        val len = data.length.toInt()
                        if (len <= 0) return@autoreleasepool ByteArray(0)
                        ByteArray(len).also { out ->
                            out.usePinned { pinned ->
                                memcpy(pinned.addressOf(0), data.bytes, data.length)
                            }
                        }
                    }
                    if (chunk.isEmpty()) break
                    channel.writeFully(chunk, 0, chunk.size)
                    remaining -= chunk.size
                }
            } finally {
                handle.closeFile()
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
    val fm = NSFileManager.defaultManager
    require(fm.fileExistsAtPath(filePath)) { "Audio file does not exist: $filePath" }
    val attributes = fm.attributesOfItemAtPath(filePath, error = null)
    val sizeBytes = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue
        ?: error("Unable to read audio file size: $filePath")
    return IosLocalAudioFileSource(
        filePath = filePath,
        fileSizeBytes = sizeBytes,
        contentType = contentType,
    )
}
