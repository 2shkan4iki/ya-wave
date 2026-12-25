package com.yawave.app.ui.state

import com.yawave.app.desktopConfigDir
import java.nio.file.Path

internal class DesktopAppSettingsStorage(
    configPath: Path = defaultConfigPath(),
) : JavaFileAppSettingsStorage({ configPath }) {
    companion object {
        fun defaultConfigPath(): Path = desktopConfigDir().resolve("config.json")
    }
}

actual fun createAppSettingsStorage(): AppSettingsStorage = DesktopAppSettingsStorage()
