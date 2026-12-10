package com.yawave.app.ui.state

import platform.Foundation.NSUserDefaults

private class IosAppSettingsStorage : AppSettingsStorage {
    private val key = "yawave_app_settings"

    override fun load(): PersistedSettings {
        val raw = NSUserDefaults.standardUserDefaults.stringForKey(key)
        return PersistedSettings.decodeOrDefault(raw)
    }

    override fun save(settings: PersistedSettings) {
        NSUserDefaults.standardUserDefaults.setObject(PersistedSettings.encode(settings), forKey = key)
    }
}

actual fun createAppSettingsStorage(): AppSettingsStorage = IosAppSettingsStorage()
