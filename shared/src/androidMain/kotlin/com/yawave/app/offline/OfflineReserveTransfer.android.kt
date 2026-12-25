package com.yawave.app.offline

import com.yawave.app.ui.assets.PlatformAssetStorage

internal actual suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile =
    createJavaOfflineReserveStagingFile(
        prefix = "reserve-",
        directory = PlatformAssetStorage.resolveCacheDir().toPath(),
    )
