package com.yawave.app.offline

internal actual suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile =
    createJavaOfflineReserveStagingFile(prefix = "yawave-reserve-")
