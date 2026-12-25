package com.yawave.app.sync.guest

import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions

actual object SyncTempCache {
    private val OWNER_ONLY_DIR_PERMS = PosixFilePermissions.fromString("rwx------")

    private fun ensurePrivateDir(dir: Path): Path {
        Files.createDirectories(dir)
        runCatching { Files.setPosixFilePermissions(dir, OWNER_ONLY_DIR_PERMS) }
        return dir
    }

    private fun rootDir(): Path {
        val xdgCache = System.getenv("XDG_CACHE_HOME")?.trim()?.takeIf { it.isNotEmpty() }
        val base = if (xdgCache != null) {
            Paths.get(xdgCache, "yawave", "sync")
        } else {
            val home = System.getProperty("user.home")?.trim()?.takeIf { it.isNotEmpty() }
            if (home != null) {
                Paths.get(home, ".cache", "yawave", "sync")
            } else {
                Paths.get(System.getProperty("java.io.tmpdir") ?: ".", "yawave-sync")
            }
        }
        return ensurePrivateDir(base)
    }

    private fun sessionDir(sessionId: String): Path {
        val safeSession = SyncTempCachePaths.sanitizeSegment(sessionId, "session")
        return ensurePrivateDir(rootDir().resolve(safeSession))
    }

    actual fun createSessionTrackPath(sessionId: String, trackId: String, extension: String): String {
        val safeTrack = SyncTempCachePaths.sanitizeSegment(trackId, "track")
        val safeExt = SyncTempCachePaths.sanitizeExtension(extension)
        return sessionDir(sessionId).resolve("$safeTrack.$safeExt").toAbsolutePath().toString()
    }

    actual fun openWriter(path: String, startOffset: Long): SyncTempWriter {
        require(startOffset >= 0L) { "startOffset must be non-negative: $startOffset" }
        val target = Paths.get(path)
        target.parent?.let { ensurePrivateDir(it) }
        val raf = RandomAccessFile(target.toFile(), "rw")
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
