package com.yawave.app.audio

object AndroidAudioVisualizerPermission {
    @Volatile
    private var requester: (() -> Unit)? = null

    fun registerRequester(handler: (() -> Unit)?) {
        requester = handler
    }

    fun requestIfNeeded() {
        requester?.invoke()
    }
}

actual fun requestAudioVisualizerPermissionIfNeeded() {
    AndroidAudioVisualizerPermission.requestIfNeeded()
}
