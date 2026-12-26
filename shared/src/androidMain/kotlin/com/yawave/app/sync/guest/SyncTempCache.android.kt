package com.yawave.app.sync.guest

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.io.RandomAccessFile

actual object SyncTempCache {
    private fun rootDir(): File {
        val base = PlatformAssetStorage.contextOrNull()?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        return File(base, "ya-wave-sync").apply { mkdirs() }
    }

    private fun sessionDir(sessionId: String): File {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        return File(rootDir(), safeSession).apply { mkdirs() }
    }

    actual fun createSessionTrackPath(sessionId: String, trackId: String, extension: String): String {
        val safeTrack = SyncTempCachePaths.sanitizeSegment(trackId, "track")
        val safeExt = SyncTempCachePaths.sanitizeExtension(extension)
        return File(sessionDir(sessionId), "$safeTrack.$safeExt").absolutePath
    }

    actual fun openWriter(path: String, startOffset: Long): SyncTempWriter {
        require(startOffset >= 0L) { "startOffset must be non-negative: $startOffset" }
        val file = File(path)
        file.parentFile?.mkdirs()
        val raf = RandomAccessFile(file, "rw")
        try {
            raf.seek(startOffset)
        } catch (err: Throwable) {
            runCatching { raf.close() }
            throw err
        }
        return object : SyncTempWriter {
            override fun write(bytes: ByteArray, length: Int) {
                require(length in 0..bytes.size) { "invalid length $length for buffer size ${bytes.size}" }
                if (length > 0) {
                    raf.write(bytes, 0, length)
                }
            }

            override fun close() {
                raf.close()
            }
        }
    }

    actual fun writeChunk(path: String, offset: Long, bytes: ByteArray, length: Int) {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length in 0..bytes.size) { "invalid length $length for buffer size ${bytes.size}" }
        val file = File(path)
        file.parentFile?.mkdirs()
        if (length == 0) {
            if (!file.exists()) file.createNewFile()
            return
        }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(offset)
            raf.write(bytes, 0, length)
        }
    }

    actual fun fileSize(path: String): Long {
        val file = File(path)
        return if (file.isFile) file.length() else 0L
    }

    actual fun exists(path: String): Boolean = File(path).isFile

    actual fun delete(path: String) {
        runCatching { File(path).delete() }
    }

    actual fun clearSession(sessionId: String) {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        runCatching { File(rootDir(), safeSession).deleteRecursively() }
    }

    actual fun clearAll() {
        runCatching { rootDir().deleteRecursively() }
    }
}
