package com.yawave.app.audio

actual object MediaPlaybackBridge {
    actual fun bindControls(handler: MediaPlaybackControlHandler?) = Unit
    actual fun updatePlayback(snapshot: MediaPlaybackSnapshot?) = Unit
    actual fun stopService() = Unit
}
