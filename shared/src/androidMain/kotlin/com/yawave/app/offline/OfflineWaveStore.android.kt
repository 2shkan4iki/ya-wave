package com.yawave.app.offline

import com.yawave.app.ui.assets.PlatformAssetStorage

private val androidOfflineWaveStore: OfflineWaveStore by lazy {
    JavaJsonOfflineWaveStore {
        PlatformAssetStorage.resolveConfigDir().toPath().resolve("offline-wave")
    }
}

actual fun createOfflineWaveStore(): OfflineWaveStore = androidOfflineWaveStore
