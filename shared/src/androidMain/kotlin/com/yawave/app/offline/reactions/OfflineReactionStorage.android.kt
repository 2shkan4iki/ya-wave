package com.yawave.app.offline.reactions

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class AndroidOfflineReactionStorage : OfflineReactionStorage {
    private fun directory(): File = File(PlatformAssetStorage.resolveConfigDir(), "offline-wave/reactions")

    override suspend fun load(uid: String): OfflineReactionSnapshot = withContext(Dispatchers.IO) {
        val file = File(directory(), "${OfflineReactionCodec.accountKey(uid)}.json")
        if (file.exists()) OfflineReactionCodec.decode(file.readText()) else OfflineReactionSnapshot()
    }

    override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) = withContext(Dispatchers.IO) {
        val directory = directory()
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create offline reactions directory" }
        val file = File(directory, "${OfflineReactionCodec.accountKey(uid)}.json")
        val temp = File.createTempFile(file.name, ".tmp", directory)
        try {
            temp.writeText(OfflineReactionCodec.encode(snapshot))
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
        Unit
    }
}

actual fun createOfflineReactionStorage(): OfflineReactionStorage = AndroidOfflineReactionStorage()
