package com.yawave.app.audio

actual object PlatformDeviceVolume {
    actual val controlsSystemVolume: Boolean = false

    actual fun getVolume(): Float? = null

    actual fun setVolume(fraction: Float) = Unit

    actual fun startObserving(onVolumeChanged: (Float) -> Unit) = Unit

    actual fun stopObserving() = Unit
}
