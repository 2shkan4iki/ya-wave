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

    private fun atomicWriteBytes(fileName: String, bytes: ByteArray) {
        val directory = directory().toPath()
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
                val file = File(directory(), "$key.json")
                if (file.exists()) file.readText() else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes("$key.json", payload.toByteArray(Charsets.UTF_8))
            }
        },
        readBinary = { name ->
            withContext(Dispatchers.IO) {
                val file = File(directory(), name)
                if (file.exists()) file.readBytes() else null
            }
        },
        writeBinary = { name, bytes ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes(name, bytes)
            }
        },
        deleteBinary = { name ->
            withContext(Dispatchers.IO) {
                File(directory(), name).delete()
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
