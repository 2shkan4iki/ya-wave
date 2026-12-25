package com.yawave.app.ui.state

import com.yawave.app.ui.assets.PlatformAssetStorage

actual fun createAppSettingsStorage(): AppSettingsStorage =
    JavaFileAppSettingsStorage {
        PlatformAssetStorage.resolveConfigDir().toPath().resolve("config.json")
    }
