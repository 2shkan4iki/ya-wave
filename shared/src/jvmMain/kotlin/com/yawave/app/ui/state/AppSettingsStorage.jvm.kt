package com.yawave.app.ui.state

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

internal class DesktopAppSettingsStorage(
    private val configPath: Path = defaultConfigPath(),
) : AppSettingsStorage {
    override fun load(): PersistedSettings {
        val raw = runCatching {
            if (Files.exists(configPath)) Files.readString(configPath) else null
        }.getOrNull()
        return PersistedSettings.decodeOrDefault(raw)
    }

    override fun save(settings: PersistedSettings) {
        val payload = PersistedSettings.encode(settings)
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

    companion object {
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
