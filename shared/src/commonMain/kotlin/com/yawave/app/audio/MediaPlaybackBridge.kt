package com.yawave.app.audio

/**
 * Snapshot of current playback state forwarded to the platform media session / foreground service.
 */
data class MediaPlaybackSnapshot(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String? = null,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val isLiked: Boolean = false,
)

/**
 * Callbacks invoked from system media controls (notification, lock screen, Bluetooth headset).
 */
interface MediaPlaybackControlHandler {
    fun onPlay()
    fun onPause()
    fun onTogglePlayPause()
    fun onNext()
    fun onPrev()
    fun onSeekTo(positionMs: Long)
    fun onToggleLike() {}
}

/**
 * Platform bridge for background media playback service and lock-screen / notification controls.
 */
expect object MediaPlaybackBridge {
    fun bindControls(handler: MediaPlaybackControlHandler?)
    fun updatePlayback(snapshot: MediaPlaybackSnapshot?)
    fun stopService()
}
