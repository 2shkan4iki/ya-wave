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
    private val delegate = JsonOfflineWaveStore(
        read = { key ->
            withContext(Dispatchers.IO) {
                val path = directory.resolve("$key.json")
                if (Files.exists(path)) Files.readString(path) else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                Files.createDirectories(directory)
                val destination = directory.resolve("$key.json")
                val temporary = Files.createTempFile(directory, "$key-", ".tmp")
                try {
                    Files.writeString(temporary, payload)
                    try {
                        Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(temporary)
                }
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
