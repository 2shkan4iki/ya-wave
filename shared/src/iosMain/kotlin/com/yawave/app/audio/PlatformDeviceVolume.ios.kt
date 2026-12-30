package com.yawave.app.audio

import kotlin.concurrent.Volatile
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.outputVolume

interface IosSystemVolumeHandler {
    fun getVolume(): Float
    fun setVolume(fraction: Float)
    fun startObserving(callback: (Float) -> Unit)
    fun stopObserving()
}

object IosSystemVolumeBridge {
    @Volatile
    private var registeredHandler: IosSystemVolumeHandler? = null

    fun register(handler: IosSystemVolumeHandler?) {
        registeredHandler = handler
    }

    internal fun handler(): IosSystemVolumeHandler? = registeredHandler
}

actual object PlatformDeviceVolume {
    actual val controlsSystemVolume: Boolean = true

    actual fun getVolume(): Float? {
        val handler = IosSystemVolumeBridge.handler()
        if (handler != null) {
            return handler.getVolume().coerceIn(0f, 1f)
        }
        return runCatching {
            AVAudioSession.sharedInstance().outputVolume.coerceIn(0f, 1f)
        }.getOrNull()
    }

    actual fun setVolume(fraction: Float) {
        IosSystemVolumeBridge.handler()?.setVolume(fraction.coerceIn(0f, 1f))
    }

    actual fun startObserving(onVolumeChanged: (Float) -> Unit) {
        IosSystemVolumeBridge.handler()?.startObserving(onVolumeChanged)
    }

    actual fun stopObserving() {
        IosSystemVolumeBridge.handler()?.stopObserving()
    }
}
