package com.yawave.app.ui.state

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File

private class AndroidAppSettingsStorage : AppSettingsStorage {
    private fun configFile(): File = File(PlatformAssetStorage.resolveConfigDir(), "config.json")

    override fun load(): PersistedSettings {
        val file = configFile()
        val path = file.path
        val hit = cached
        if (hit != null && cachedPath == path) return hit
        return synchronized(lock) {
            val lockedHit = cached
            if (lockedHit != null && cachedPath == path) return@synchronized lockedHit
            val raw = runCatching {
                if (file.isFile && file.canRead()) file.readText() else null
            }.getOrNull()
            PersistedSettings.decodeOrDefault(raw).also { decoded ->
                cachedPath = path
                cached = decoded
            }
        }
    }

    override fun save(settings: PersistedSettings) {
        val normalized = settings.normalized()
        val payload = PersistedSettings.encode(normalized)
        synchronized(lock) {
            val dst = configFile()
            cachedPath = dst.path
            cached = normalized
            runCatching {
                dst.parentFile?.mkdirs()
                val tmp = File(dst.parentFile, "${dst.name}.tmp")
                tmp.writeText(payload)
                if (!tmp.renameTo(dst)) {
                    dst.writeText(payload)
                    tmp.delete()
                }
            }.let {}
        }
    }

    companion object {
        private val lock = Any()

        @Volatile
        private var cachedPath: String? = null

        @Volatile
        private var cached: PersistedSettings? = null
    }
}

actual fun createAppSettingsStorage(): AppSettingsStorage = AndroidAppSettingsStorage()
