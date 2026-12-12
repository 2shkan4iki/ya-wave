package com.yawave.app.offline.reactions

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class DesktopOfflineReactionStorage(
    private val directory: Path = Paths.get(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            ?: Paths.get(System.getProperty("user.home") ?: ".", ".config").toString(),
        "yawave", "offline-wave", "reactions",
    ),
) : OfflineReactionStorage {
    override suspend fun load(uid: String): OfflineReactionSnapshot = withContext(Dispatchers.IO) {
        val path = directory.resolve("${OfflineReactionCodec.accountKey(uid)}.json")
        if (Files.exists(path)) OfflineReactionCodec.decode(Files.readString(path)) else OfflineReactionSnapshot()
    }

    override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) = withContext(Dispatchers.IO) {
        Files.createDirectories(directory)
        val path = directory.resolve("${OfflineReactionCodec.accountKey(uid)}.json")
        val temp = Files.createTempFile(directory, path.fileName.toString(), ".tmp")
        try {
            Files.writeString(temp, OfflineReactionCodec.encode(snapshot))
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        Unit
    }
}

actual fun createOfflineReactionStorage(): OfflineReactionStorage = DesktopOfflineReactionStorage()
