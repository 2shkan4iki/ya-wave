package com.yawave.app.offline.reactions

import com.yawave.app.desktopConfigDir
import java.nio.file.Path

internal class DesktopOfflineReactionStorage(
    directory: Path = desktopConfigDir().resolve("offline-wave").resolve("reactions"),
) : JavaFileOfflineReactionStorage({ directory })

actual fun createOfflineReactionStorage(): OfflineReactionStorage = DesktopOfflineReactionStorage()
