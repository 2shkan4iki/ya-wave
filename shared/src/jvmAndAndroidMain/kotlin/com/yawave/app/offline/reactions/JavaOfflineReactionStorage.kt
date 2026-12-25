package com.yawave.app.offline.reactions

import com.yawave.app.offline.atomicWriteBytes
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal open class JavaFileOfflineReactionStorage(
    private val directoryProvider: () -> Path,
) : OfflineReactionStorage {
    override suspend fun load(uid: String): OfflineReactionSnapshot = withContext(Dispatchers.IO) {
        val file = directoryProvider().resolve("${OfflineReactionCodec.accountKey(uid)}.json").toFile()
        if (file.exists()) OfflineReactionCodec.decode(file.readText(Charsets.UTF_8)) else OfflineReactionSnapshot()
    }

    override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) = withContext(Dispatchers.IO) {
        val fileName = "${OfflineReactionCodec.accountKey(uid)}.json"
        atomicWriteBytes(
            directory = directoryProvider(),
            fileName = fileName,
            bytes = OfflineReactionCodec.encode(snapshot).toByteArray(Charsets.UTF_8),
        )
    }
}
