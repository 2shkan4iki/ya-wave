package com.yawave.app.audio

actual object MediaPlaybackBridge {
    @Volatile
    var controlHandler: MediaPlaybackControlHandler? = null
        private set

    @Volatile
    var latestSnapshot: MediaPlaybackSnapshot? = null
        private set

    @Volatile
    private var serviceUpdateListener: ((MediaPlaybackSnapshot?) -> Unit)? = null

    @Volatile
    private var serviceStopListener: (() -> Unit)? = null

    @Volatile
    private var widgetUpdateListener: ((MediaPlaybackSnapshot?) -> Unit)? = null

    fun registerServiceHooks(
        onUpdate: (MediaPlaybackSnapshot?) -> Unit,
        onStop: () -> Unit,
    ) {
        serviceUpdateListener = onUpdate
        serviceStopListener = onStop
    }

    fun registerWidgetListener(onUpdate: ((MediaPlaybackSnapshot?) -> Unit)?) {
        widgetUpdateListener = onUpdate
    }

    actual fun bindControls(handler: MediaPlaybackControlHandler?) {
        controlHandler = handler
    }

    actual fun updatePlayback(snapshot: MediaPlaybackSnapshot?) {
        latestSnapshot = snapshot
        serviceUpdateListener?.invoke(snapshot)
        widgetUpdateListener?.invoke(snapshot)
    }

    actual fun stopService() {
        latestSnapshot = null
        serviceStopListener?.invoke()
        widgetUpdateListener?.invoke(null)
    }
}
