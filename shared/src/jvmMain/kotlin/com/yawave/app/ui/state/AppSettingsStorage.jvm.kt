package com.yawave.app.ui.state

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

internal class DesktopAppSettingsStorage(
    private val configPath: Path = defaultConfigPath(),
) : AppSettingsStorage {
    private val cacheKey: Path = configPath.toAbsolutePath().normalize()

    override fun load(): PersistedSettings {
        cache[cacheKey]?.let { return it }
        return synchronized(cacheLock) {
            cache[cacheKey]?.let { return it }
            val raw = runCatching {
                if (Files.exists(configPath)) Files.readString(configPath) else null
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
            cache[cacheKey] = normalized
            runCatching {
                configPath.parent?.let { Files.createDirectories(it) }
                val tmp = configPath.resolveSibling("${configPath.fileName}.tmp")
                Files.writeString(tmp, payload)
                try {
                    Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING)
                }
            }.let {}
        }
    }

    companion object {
        private val cacheLock = Any()
        private val cache = ConcurrentHashMap<Path, PersistedSettings>()

        fun defaultConfigPath(): Path {
            val home = System.getProperty("user.home") ?: "."
            val configBase = System.getenv("XDG_CONFIG_HOME")
                ?.takeIf { it.isNotBlank() }
                ?: Paths.get(home, ".config").toString()
            return Paths.get(configBase, "yawave", "config.json")
        }
    }
}

actual fun createAppSettingsStorage(): AppSettingsStorage = DesktopAppSettingsStorage()
