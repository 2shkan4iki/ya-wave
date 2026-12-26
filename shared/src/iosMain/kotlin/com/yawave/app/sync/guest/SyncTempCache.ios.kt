@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.sync.guest

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.seekToFileOffset
import platform.Foundation.writeData

actual object SyncTempCache {
    private fun rootPath(): String {
        val base = NSTemporaryDirectory().trimEnd('/')
        val dir = "$base/yawave-sync"
        ensureDirectory(dir)
        return dir
    }

    private fun sessionDir(sessionId: String): String {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        val dir = "${rootPath()}/$safeSession"
        ensureDirectory(dir)
        return dir
    }

    private fun ensureDirectory(path: String) {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) {
            fm.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
    }

    actual fun createSessionTrackPath(sessionId: String, trackId: String, extension: String): String {
        val safeTrack = SyncTempCachePaths.sanitizeSegment(trackId, "track")
        val safeExt = SyncTempCachePaths.sanitizeExtension(extension)
        return "${sessionDir(sessionId)}/$safeTrack.$safeExt"
    }

    actual fun openWriter(path: String, startOffset: Long): SyncTempWriter {
        require(startOffset >= 0L) { "startOffset must be non-negative: $startOffset" }
        val slashIdx = path.lastIndexOf('/')
        if (slashIdx > 0) {
            ensureDirectory(path.substring(0, slashIdx))
        }
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) {
            fm.createFileAtPath(path, contents = null, attributes = null)
        }
        val handle = NSFileHandle.fileHandleForWritingAtPath(path)
            ?: error("Cannot open temp cache file for writing: $path")
        try {
            handle.seekToFileOffset(startOffset.toULong())
        } catch (err: Throwable) {
            runCatching { handle.closeFile() }
            throw err
        }
        return object : SyncTempWriter {
            override fun write(bytes: ByteArray, length: Int) {
                require(length in 0..bytes.size) { "invalid length $length for buffer size ${bytes.size}" }
                if (length == 0) return
                autoreleasepool {
                    bytes.usePinned { pinned ->
                        val data = NSData.create(
                            bytes = pinned.addressOf(0),
                            length = length.toULong(),
                        )
                        handle.writeData(data)
                    }
                }
            }

            override fun close() {
                handle.closeFile()
            }
        }
    }

    actual fun writeChunk(path: String, offset: Long, bytes: ByteArray, length: Int) {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length in 0..bytes.size) { "invalid length $length for buffer size ${bytes.size}" }
        val slashIdx = path.lastIndexOf('/')
        if (slashIdx > 0) {
            ensureDirectory(path.substring(0, slashIdx))
        }
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) {
            fm.createFileAtPath(path, contents = null, attributes = null)
        }
        if (length == 0) return

        val handle = NSFileHandle.fileHandleForWritingAtPath(path)
            ?: error("Cannot open temp cache file for writing: $path")
        try {
            handle.seekToFileOffset(offset.toULong())
            autoreleasepool {
                bytes.usePinned { pinned ->
                    val data = NSData.create(
                        bytes = pinned.addressOf(0),
                        length = length.toULong(),
                    )
                    handle.writeData(data)
                }
            }
        } finally {
            handle.closeFile()
        }
    }

    actual fun fileSize(path: String): Long {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return 0L
        val attributes = fm.attributesOfItemAtPath(path, error = null) ?: return 0L
        return (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
    }

    actual fun exists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

    actual fun delete(path: String) {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }

    actual fun clearSession(sessionId: String) {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        NSFileManager.defaultManager.removeItemAtPath("${rootPath()}/$safeSession", error = null)
    }

    actual fun clearAll() {
        NSFileManager.defaultManager.removeItemAtPath(rootPath(), error = null)
    }
}
