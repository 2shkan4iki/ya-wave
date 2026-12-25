package com.yawave.app.offline

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class DesktopOfflineWaveStore(
    private val directory: Path = defaultDirectory(),
) : OfflineWaveStore {
    private fun atomicWriteBytes(fileName: String, bytes: ByteArray) {
        Files.createDirectories(directory)
        val destination = directory.resolve(fileName)
        val temporary = Files.createTempFile(directory, "$fileName-", ".tmp")
        try {
            Files.write(temporary, bytes)
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private val delegate = JsonOfflineWaveStore(
        read = { key ->
            withContext(Dispatchers.IO) {
                val path = directory.resolve("$key.json")
                if (Files.exists(path)) Files.readString(path) else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes("$key.json", payload.toByteArray(Charsets.UTF_8))
            }
        },
        readBinary = { name ->
            withContext(Dispatchers.IO) {
                val path = directory.resolve(name)
                if (Files.exists(path)) Files.readAllBytes(path) else null
            }
        },
        writeBinary = { name, bytes ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes(name, bytes)
            }
        },
        deleteBinary = { name ->
            withContext(Dispatchers.IO) {
                Files.deleteIfExists(directory.resolve(name))
            }
        },
    )

    override suspend fun load(uid: String): OfflineWaveSnapshot = delegate.load(uid)
    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = delegate.save(uid, snapshot)
    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        delegate.update(uid, transform)

    companion object {
        private fun defaultDirectory(): Path {
            val home = System.getProperty("user.home") ?: "."
            val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                ?: Paths.get(home, ".config").toString()
            return Paths.get(config, "yawave", "offline-wave")
        }
    }
}

private val desktopOfflineWaveStore: OfflineWaveStore by lazy { DesktopOfflineWaveStore() }

actual fun createOfflineWaveStore(): OfflineWaveStore = desktopOfflineWaveStore

internal actual fun deleteOfflineReserveStagedFile(path: String) {
    Files.deleteIfExists(Paths.get(path))
}
