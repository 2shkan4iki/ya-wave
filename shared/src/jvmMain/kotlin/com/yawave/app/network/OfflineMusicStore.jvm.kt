package com.yawave.app.network

import com.yawave.app.desktopConfigDir
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val offlineIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal fun OfflineMusicStore.baseDir(): Path = OfflineMusicStorePlatform.baseDir()

internal actual object OfflineMusicStorePlatform {
    internal fun baseDir(): Path = desktopConfigDir().resolve("offline")

    actual fun baseDirPath(): String? = baseDir().toAbsolutePath().toString()

    actual fun ensureDirectory(path: String): Boolean = runCatching {
        Files.createDirectories(Paths.get(path))
        true
    }.getOrDefault(false)

    actual fun resolvePath(dir: String, name: String): String =
        Paths.get(dir).resolve(name).toAbsolutePath().toString()

    actual fun fileExists(path: String): Boolean = Files.exists(Paths.get(path))

    actual fun isRegularFile(path: String): Boolean = Files.isRegularFile(Paths.get(path))

    actual fun directoryExists(path: String): Boolean = Files.isDirectory(Paths.get(path))

    actual fun deleteFile(path: String): Boolean =
        runCatching { Files.deleteIfExists(Paths.get(path)) }.getOrDefault(false)

    actual fun deleteDirRecursively(path: String): Boolean =
        runCatching { Paths.get(path).toFile().deleteRecursively() }.getOrDefault(false)

    actual fun readIndexText(baseDir: String): String? {
        val idx = Paths.get(baseDir).resolve(OfflineMusicStore.INDEX_FILE)
        if (!Files.isRegularFile(idx)) return null
        return runCatching { Files.readString(idx) }.getOrNull()
    }

    private fun moveWithAtomicFallback(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    actual fun writeIndexTextAtomic(baseDir: String, content: String): Boolean = runCatching {
        val base = Paths.get(baseDir)
        Files.createDirectories(base)
        val idx = base.resolve(OfflineMusicStore.INDEX_FILE)
        val tmp = base.resolve("${OfflineMusicStore.INDEX_FILE}.tmp")
        Files.writeString(tmp, content)
        moveWithAtomicFallback(tmp, idx)
        true
    }.getOrDefault(false)

    actual fun readTextFile(path: String): String? {
        val file = Paths.get(path)
        if (!Files.isRegularFile(file)) return null
        return runCatching { Files.readString(file) }.getOrNull()
    }

    actual fun writeTextFileAtomic(path: String, content: String): Boolean = runCatching {
        val file = Paths.get(path)
        file.parent?.let { Files.createDirectories(it) }
        val tmp = Paths.get("$path.tmp")
        Files.writeString(tmp, content)
        moveWithAtomicFallback(tmp, file)
        true
    }.getOrDefault(false)

    actual fun writeBytesAtomic(path: String, bytes: ByteArray): Boolean = runCatching {
        val target = Paths.get(path)
        target.parent?.let { Files.createDirectories(it) }
        val temp = target.resolveSibling("${target.fileName}.part")
        Files.write(temp, bytes)
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong()
    }.getOrDefault(false)

    actual fun writeTempBytes(path: String, bytes: ByteArray): Long {
        Files.write(Paths.get(path), bytes)
        return bytes.size.toLong()
    }

    actual fun copyTempFile(sourcePath: String, destPath: String): Long {
        val source = Paths.get(sourcePath)
        require(Files.isRegularFile(source) && Files.size(source) > 0L) { "Staging file is missing or empty" }
        val destination = Paths.get(destPath)
        Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING)
        return Files.size(destination)
    }

    actual fun moveOrCopyTempFile(sourcePath: String, destPath: String): Long {
        val source = Paths.get(sourcePath)
        require(Files.isRegularFile(source) && Files.size(source) > 0L) { "Staging file is missing or empty" }
        val destination = Paths.get(destPath)
        val moved = runCatching {
            moveWithAtomicFallback(source, destination)
            true
        }.getOrDefault(false)
        if (moved && Files.isRegularFile(destination)) {
            return Files.size(destination)
        }
        Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING)
        return Files.size(destination)
    }

    actual fun moveAtomic(sourcePath: String, targetPath: String): Boolean = runCatching {
        moveWithAtomicFallback(Paths.get(sourcePath), Paths.get(targetPath))
        true
    }.getOrDefault(false)

    actual fun uniqueStagingName(meta: OfflineTrackMeta): String = ".staging-${UUID.randomUUID()}.tmp"

    actual fun readableFileUri(path: String): String? = Paths.get(path)
        .takeIf { Files.isRegularFile(it) && Files.isReadable(it) }
        ?.toAbsolutePath()
        ?.toUri()
        ?.toString()

    actual fun fileUri(path: String): String = Paths.get(path).toAbsolutePath().toUri().toString()

    actual fun listFileNames(dir: String): Set<String> =
        Paths.get(dir).toFile().list()?.toHashSet() ?: emptySet()
}
