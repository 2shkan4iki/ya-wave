package com.yawave.app.offline

import com.yawave.app.desktopConfigDir
import java.nio.file.Path

internal class DesktopOfflineWaveStore(
    directory: Path = desktopConfigDir().resolve("offline-wave"),
) : JavaJsonOfflineWaveStore({ directory })

private val desktopOfflineWaveStore: OfflineWaveStore by lazy { DesktopOfflineWaveStore() }

actual fun createOfflineWaveStore(): OfflineWaveStore = desktopOfflineWaveStore
