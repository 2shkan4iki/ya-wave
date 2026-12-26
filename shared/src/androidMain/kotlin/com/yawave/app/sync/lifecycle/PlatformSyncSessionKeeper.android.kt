package com.yawave.app.sync.lifecycle

actual object PlatformSyncSessionKeeper {
    @Volatile
    var activeRoomTitle: String? = null
        private set

    @Volatile
    var isHostSession: Boolean = false
        private set

    @Volatile
    private var serviceStartListener: ((roomTitle: String, isHost: Boolean) -> Unit)? = null

    @Volatile
    private var serviceStopListener: (() -> Unit)? = null

    @Volatile
    private var lifecycleListener: ((SyncLifecycleEvent) -> Unit)? = null

    fun registerServiceHooks(
        onStart: (roomTitle: String, isHost: Boolean) -> Unit,
        onStop: () -> Unit,
    ) {
        serviceStartListener = onStart
        serviceStopListener = onStop
        val title = activeRoomTitle
        if (title != null) {
            onStart(title, isHostSession)
        }
    }

    fun dispatchLifecycleEvent(event: SyncLifecycleEvent) {
        lifecycleListener?.invoke(event)
    }

    actual fun acquireHostSession(roomTitle: String) {
        activeRoomTitle = roomTitle
        isHostSession = true
        serviceStartListener?.invoke(roomTitle, true)
    }

    actual fun acquireGuestSession(roomTitle: String) {
        activeRoomTitle = roomTitle
        isHostSession = false
        serviceStartListener?.invoke(roomTitle, false)
    }

    actual fun releaseSession() {
        activeRoomTitle = null
        isHostSession = false
        serviceStopListener?.invoke()
    }

    actual fun setLifecycleListener(listener: ((SyncLifecycleEvent) -> Unit)?) {
        lifecycleListener = listener
    }
}
