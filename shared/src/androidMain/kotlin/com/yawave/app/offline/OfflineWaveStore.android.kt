package com.yawave.app.offline

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class AndroidOfflineWaveStore : OfflineWaveStore {
    private fun directory(): File = File(PlatformAssetStorage.resolveConfigDir(), "offline-wave")

    private val delegate = JsonOfflineWaveStore(
        read = { key ->
            withContext(Dispatchers.IO) {
                val file = File(directory(), "$key.json")
                if (file.exists()) file.readText() else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                val directory = directory().toPath()
                Files.createDirectories(directory)
                val destination = directory.resolve("$key.json")
                val temporary = Files.createTempFile(directory, "$key-", ".tmp")
                try {
                    Files.write(temporary, payload.toByteArray(Charsets.UTF_8))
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
}

private val androidOfflineWaveStore: OfflineWaveStore by lazy { AndroidOfflineWaveStore() }

actual fun createOfflineWaveStore(): OfflineWaveStore = androidOfflineWaveStore

internal actual fun deleteOfflineReserveStagedFile(path: String) {
    File(path).delete()
}
