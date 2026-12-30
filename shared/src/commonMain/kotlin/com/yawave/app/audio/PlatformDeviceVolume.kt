package com.yawave.app.audio

expect object PlatformDeviceVolume {
    /** True on smartphones (Android / iOS) where sync controls OS media volume. */
    val controlsSystemVolume: Boolean

    /** Current OS media volume in [0f, 1f], or null if unsupported/unavailable. */
    fun getVolume(): Float?

    /** Sets OS media volume to [fraction] in [0f, 1f]. */
    fun setVolume(fraction: Float)

    /** Starts observing hardware volume button / OS volume changes (invokes onVolumeChanged with [0f, 1f]). */
    fun startObserving(onVolumeChanged: (Float) -> Unit)

    /** Stops observing OS volume changes. */
    fun stopObserving()
}
