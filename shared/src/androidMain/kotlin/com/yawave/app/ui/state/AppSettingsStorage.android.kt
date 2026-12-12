package com.yawave.app.ui.state

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File

private class AndroidAppSettingsStorage : AppSettingsStorage {
    private val lock = Any()

    private fun configFile(): File = File(PlatformAssetStorage.resolveConfigDir(), "config.json")

    override fun load(): PersistedSettings = synchronized(lock) {
        val file = configFile()
        val raw = runCatching {
            if (file.isFile && file.canRead()) file.readText() else null
        }.getOrNull()
        PersistedSettings.decodeOrDefault(raw)
    }

    override fun save(settings: PersistedSettings) = synchronized(lock) {
        val payload = PersistedSettings.encode(settings)
        runCatching {
            val dst = configFile()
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

actual fun createAppSettingsStorage(): AppSettingsStorage = AndroidAppSettingsStorage()
