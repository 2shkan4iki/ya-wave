package com.yawave.app.sync.lifecycle

actual object PlatformSyncSessionKeeper {
    actual fun acquireHostSession(roomTitle: String) = Unit
    actual fun acquireGuestSession(roomTitle: String) = Unit
    actual fun releaseSession() = Unit
    actual fun setLifecycleListener(listener: ((SyncLifecycleEvent) -> Unit)?) = Unit
}
