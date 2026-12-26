package com.yawave.app.offline.reactions

import com.yawave.app.ui.assets.PlatformAssetStorage

actual fun createOfflineReactionStorage(): OfflineReactionStorage =
    JavaFileOfflineReactionStorage {
        PlatformAssetStorage.resolveConfigDir().toPath().resolve("offline-wave").resolve("reactions")
    }
