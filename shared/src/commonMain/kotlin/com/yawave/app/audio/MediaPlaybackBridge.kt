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
    val playbackRate: Float = 1f,
    val isBuffering: Boolean = false,
)

/** Whether the media session's track description or artwork needs publishing. */
fun MediaPlaybackSnapshot.needsMediaMetadataUpdate(
    previous: MediaPlaybackSnapshot?,
    artworkChanged: Boolean = false,
): Boolean = artworkChanged || previous == null ||
    trackId != previous.trackId || title != previous.title || artist != previous.artist ||
    album != previous.album || coverUrl != previous.coverUrl || durationMs != previous.durationMs

/** Whether the notification's visible content or controls need publishing. */
fun MediaPlaybackSnapshot.needsMediaNotificationUpdate(
    previous: MediaPlaybackSnapshot?,
    artworkChanged: Boolean = false,
): Boolean = artworkChanged || previous == null ||
    trackId != previous.trackId || title != previous.title || artist != previous.artist ||
    album != previous.album || coverUrl != previous.coverUrl ||
    isPlaying != previous.isPlaying || isLiked != previous.isLiked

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
