package com.yawave.app.sync.lifecycle

enum class SyncLifecycleEvent {
    EnteredBackground,
    WillEnterForeground,
}

expect object PlatformSyncSessionKeeper {
    fun acquireHostSession(roomTitle: String)
    fun acquireGuestSession(roomTitle: String)
    fun releaseSession()
    fun setLifecycleListener(listener: ((SyncLifecycleEvent) -> Unit)?)
}
