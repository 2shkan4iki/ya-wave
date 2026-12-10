package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyIsLiveStream
import platform.MediaPlayer.MPNowPlayingInfoPropertyMediaType
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPNowPlayingInfoMediaTypeAudio
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage
import kotlin.math.abs
import kotlin.time.TimeSource

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
) {
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnSeekToSec by rememberUpdatedState(onSeekToSec)
    val currentOnToggleLike by rememberUpdatedState(onToggleLike)

    var loadedArtwork by remember { mutableStateOf<Pair<String, MPMediaItemArtwork>?>(null) }
    var seekSyncEpoch by remember { mutableIntStateOf(0) }

    val positionTracker = remember {
        object {
            var trackId: String? = null
            var lastPositionMs: Long = 0L
            var lastMark = TimeSource.Monotonic.markNow()
            var wasPlaying: Boolean = false
            var forceSyncOnNextPosition: Boolean = false
        }
    }

    // Detect in-app seeks (> 1.5s drift from extrapolated elapsed time) or forced lock-screen seek syncs
    LaunchedEffect(metadata?.positionMs) {
        if (metadata != null && metadata.trackId == positionTracker.trackId && metadata.isPlaying == positionTracker.wasPlaying) {
            val elapsedSinceLastMs = if (positionTracker.wasPlaying) {
                positionTracker.lastMark.elapsedNow().inWholeMilliseconds
            } else {
                0L
            }
            val expectedMs = positionTracker.lastPositionMs + elapsedSinceLastMs
            if (positionTracker.forceSyncOnNextPosition || abs(metadata.positionMs - expectedMs) > 1500L) {
                positionTracker.forceSyncOnNextPosition = false
                positionTracker.lastPositionMs = metadata.positionMs
                positionTracker.lastMark = TimeSource.Monotonic.markNow()
                seekSyncEpoch++
            }
        }
    }

    DisposableEffect(Unit) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.enabled = true
        center.pauseCommand.enabled = true
        center.togglePlayPauseCommand.enabled = true
        center.stopCommand.enabled = true
        center.nextTrackCommand.enabled = true
        center.previousTrackCommand.enabled = true
        center.changePlaybackPositionCommand.enabled = true
        center.likeCommand.enabled = true
        center.likeCommand.active = false
        center.likeCommand.localizedTitle = "Like"
        center.likeCommand.localizedShortTitle = "Like"

        val playTarget = center.playCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Play, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val pauseTarget = center.pauseCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val toggleTarget = center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val stopTarget = center.stopCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Stop, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val nextTarget = center.nextTrackCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val prevTarget = center.previousTrackCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.PrevTrack, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val seekTarget = center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val posEvent = event as? MPChangePlaybackPositionCommandEvent
                ?: return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            val rawPos = posEvent.positionTime
            if (!rawPos.isFinite()) {
                return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            }
            val targetSec = rawPos.coerceAtLeast(0.0).toFloat()
            positionTracker.forceSyncOnNextPosition = true
            currentOnSeekToSec(targetSec)
            MPRemoteCommandHandlerStatusSuccess
        }
        val likeTarget = center.likeCommand.addTargetWithHandler { _ ->
            currentOnToggleLike()
            MPRemoteCommandHandlerStatusSuccess
        }

        onDispose {
            center.playCommand.removeTarget(playTarget)
            center.pauseCommand.removeTarget(pauseTarget)
            center.togglePlayPauseCommand.removeTarget(toggleTarget)
            center.stopCommand.removeTarget(stopTarget)
            center.nextTrackCommand.removeTarget(nextTarget)
            center.previousTrackCommand.removeTarget(prevTarget)
            center.changePlaybackPositionCommand.removeTarget(seekTarget)
            center.likeCommand.removeTarget(likeTarget)
            MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
        }
    }

    LaunchedEffect(metadata?.coverUrl) {
        val url = metadata?.coverUrl?.takeIf { it.isNotBlank() }
        if (url == null) {
            loadedArtwork = null
            return@LaunchedEffect
        }
        if (loadedArtwork?.first == url) return@LaunchedEffect
        loadedArtwork = null

        val artwork = withContext(Dispatchers.IO) {
            runCatching {
                val nsUrl = NSURL.URLWithString(url) ?: return@runCatching null
                val data = NSData.dataWithContentsOfURL(nsUrl) ?: return@runCatching null
                val image = UIImage.imageWithData(data) ?: return@runCatching null
                MPMediaItemArtwork(boundsSize = image.size) { _ -> image }
            }.getOrNull()
        }
        if (artwork != null) {
            loadedArtwork = url to artwork
        }
    }

    LaunchedEffect(
        metadata?.trackId,
        metadata?.title,
        metadata?.artists,
        metadata?.album,
        metadata?.durationMs,
        metadata?.isPlaying,
        metadata?.canGoNext,
        metadata?.canGoPrevious,
        metadata?.isLiked,
        loadedArtwork,
        seekSyncEpoch,
    ) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.nextTrackCommand.enabled = metadata?.canGoNext ?: false
        center.previousTrackCommand.enabled = metadata?.canGoPrevious ?: false
        center.changePlaybackPositionCommand.enabled = (metadata?.durationMs ?: 0L) > 0L
        center.likeCommand.enabled = metadata != null
        center.likeCommand.active = metadata?.isLiked ?: false

        val infoCenter = MPNowPlayingInfoCenter.defaultCenter()
        if (metadata == null) {
            positionTracker.trackId = null
            positionTracker.forceSyncOnNextPosition = false
            infoCenter.nowPlayingInfo = null
        } else {
            positionTracker.trackId = metadata.trackId
            positionTracker.lastPositionMs = metadata.positionMs
            positionTracker.lastMark = TimeSource.Monotonic.markNow()
            positionTracker.wasPlaying = metadata.isPlaying
            positionTracker.forceSyncOnNextPosition = false

            val info = mutableMapOf<Any?, Any?>(
                MPMediaItemPropertyTitle to metadata.title,
                MPMediaItemPropertyArtist to metadata.artists.joinToString(", "),
                MPMediaItemPropertyAlbumTitle to metadata.album,
                MPMediaItemPropertyPlaybackDuration to (metadata.durationMs / 1000.0),
                MPNowPlayingInfoPropertyElapsedPlaybackTime to (metadata.positionMs / 1000.0),
                MPNowPlayingInfoPropertyPlaybackRate to (if (metadata.isPlaying) 1.0 else 0.0),
                MPNowPlayingInfoPropertyMediaType to MPNowPlayingInfoMediaTypeAudio.toLong(),
                MPNowPlayingInfoPropertyIsLiveStream to false,
            )
            val artwork = loadedArtwork?.takeIf { it.first == metadata.coverUrl }?.second
            if (artwork != null) {
                info[MPMediaItemPropertyArtwork] = artwork
            }
            infoCenter.nowPlayingInfo = info
        }
    }
}
