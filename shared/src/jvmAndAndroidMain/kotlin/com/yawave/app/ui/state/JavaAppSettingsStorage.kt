package com.yawave.app.ui.state

import com.yawave.app.offline.atomicWriteBytes
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

internal open class JavaFileAppSettingsStorage(
    private val configPathProvider: () -> Path,
) : AppSettingsStorage {
    override fun load(): PersistedSettings {
        val configPath = configPathProvider()
        val cacheKey = configPath.toAbsolutePath().normalize()
        cache[cacheKey]?.let { return it }
        return synchronized(cacheLock) {
            cache[cacheKey]?.let { return it }
            val file = configPath.toFile()
            val raw = runCatching {
                if (file.isFile && file.canRead()) file.readText(Charsets.UTF_8) else null
            }.getOrNull()
            PersistedSettings.decodeOrDefault(raw).also { decoded ->
                cache[cacheKey] = decoded
            }
        }
    }

    override fun save(settings: PersistedSettings) {
        val normalized = settings.normalized()
        val payload = PersistedSettings.encode(normalized)
        synchronized(cacheLock) {
            val configPath = configPathProvider().toAbsolutePath().normalize()
            cache[configPath] = normalized
            runCatching {
                val parent = configPath.parent ?: return@runCatching
                atomicWriteBytes(parent, configPath.fileName.toString(), payload.toByteArray(Charsets.UTF_8))
            }.let {}
        }
    }

    private companion object {
        val cacheLock = Any()
        val cache = ConcurrentHashMap<Path, PersistedSettings>()
    }
}
