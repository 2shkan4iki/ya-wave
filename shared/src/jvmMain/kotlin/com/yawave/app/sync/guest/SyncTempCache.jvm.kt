package com.yawave.app.sync.guest

import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

actual object SyncTempCache {
    private fun rootDir(): Path {
        val tmp = System.getProperty("java.io.tmpdir") ?: "."
        return Paths.get(tmp, "yawave-sync").also { Files.createDirectories(it) }
    }

    private fun sessionDir(sessionId: String): Path {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        return rootDir().resolve(safeSession).also { Files.createDirectories(it) }
    }

    actual fun createSessionTrackPath(sessionId: String, trackId: String, extension: String): String {
        val safeTrack = SyncTempCachePaths.sanitizeSegment(trackId, "track")
        val safeExt = SyncTempCachePaths.sanitizeExtension(extension)
        return sessionDir(sessionId).resolve("$safeTrack.$safeExt").toAbsolutePath().toString()
    }

    actual fun writeChunk(path: String, offset: Long, bytes: ByteArray, length: Int) {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length in 0..bytes.size) { "invalid length $length for buffer size ${bytes.size}" }
        val target = Paths.get(path)
        target.parent?.let { Files.createDirectories(it) }
        if (length == 0) {
            if (!Files.exists(target)) Files.createFile(target)
            return
        }
        RandomAccessFile(target.toFile(), "rw").use { raf ->
            raf.seek(offset)
            raf.write(bytes, 0, length)
        }
    }

    actual fun fileSize(path: String): Long {
        val target = Paths.get(path)
        return if (Files.isRegularFile(target)) Files.size(target) else 0L
    }

    actual fun exists(path: String): Boolean = Files.isRegularFile(Paths.get(path))

    actual fun delete(path: String) {
        runCatching { Files.deleteIfExists(Paths.get(path)) }
    }

    actual fun clearSession(sessionId: String) {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        runCatching { rootDir().resolve(safeSession).toFile().deleteRecursively() }
    }

    actual fun clearAll() {
        runCatching { rootDir().toFile().deleteRecursively() }
    }
}
