package com.yawave.app.offline

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun atomicWriteBytes(directory: Path, fileName: String, bytes: ByteArray) {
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

internal open class JavaJsonOfflineWaveStore(
    private val directoryProvider: () -> Path,
) : OfflineWaveStore {
    private val delegate = JsonOfflineWaveStore(
        read = { key ->
            withContext(Dispatchers.IO) {
                val file = directoryProvider().resolve("$key.json").toFile()
                if (file.exists()) file.readText(Charsets.UTF_8) else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes(directoryProvider(), "$key.json", payload.toByteArray(Charsets.UTF_8))
            }
        },
        readBinary = { name ->
            withContext(Dispatchers.IO) {
                val path = directoryProvider().resolve(name)
                if (Files.exists(path)) Files.readAllBytes(path) else null
            }
        },
        writeBinary = { name, bytes ->
            withContext(Dispatchers.IO) {
                atomicWriteBytes(directoryProvider(), name, bytes)
            }
        },
        deleteBinary = { name ->
            withContext(Dispatchers.IO) {
                Files.deleteIfExists(directoryProvider().resolve(name))
            }
        },
    )

    override suspend fun load(uid: String): OfflineWaveSnapshot = delegate.load(uid)
    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = delegate.save(uid, snapshot)
    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        delegate.update(uid, transform)
}

internal actual fun deleteOfflineReserveStagedFile(path: String) {
    File(path).delete()
}
