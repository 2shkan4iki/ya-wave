package com.yawave.app.ui.state

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File

private class AndroidAppSettingsStorage : AppSettingsStorage {
    private fun configFile(): File = File(PlatformAssetStorage.resolveConfigDir(), "config.json")

    override fun load(): PersistedSettings {
        val file = configFile()
        val raw = runCatching {
            if (file.isFile && file.canRead()) file.readText() else null
        }.getOrNull()
        return PersistedSettings.decodeOrDefault(raw)
    }

    override fun save(settings: PersistedSettings) {
        val payload = PersistedSettings.encode(settings)
        runCatching {
            val dst = configFile()
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, "${dst.name}.tmp")
            tmp.writeText(payload)
            tmp.renameTo(dst)
        }.let {}
    }
}

actual fun createAppSettingsStorage(): AppSettingsStorage = AndroidAppSettingsStorage()
