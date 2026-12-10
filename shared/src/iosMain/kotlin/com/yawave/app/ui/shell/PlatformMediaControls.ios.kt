package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.yawave.app.ui.state.SystemMediaAction
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess

@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
) {
    val currentOnAction by rememberUpdatedState(onAction)

    DisposableEffect(Unit) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.enabled = true
        center.pauseCommand.enabled = true
        center.togglePlayPauseCommand.enabled = true
        center.stopCommand.enabled = true
        center.nextTrackCommand.enabled = true
        center.previousTrackCommand.enabled = true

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

        onDispose {
            center.playCommand.removeTarget(playTarget)
            center.pauseCommand.removeTarget(pauseTarget)
            center.togglePlayPauseCommand.removeTarget(toggleTarget)
            center.stopCommand.removeTarget(stopTarget)
            center.nextTrackCommand.removeTarget(nextTarget)
            center.previousTrackCommand.removeTarget(prevTarget)
            MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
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
    ) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.nextTrackCommand.enabled = metadata?.canGoNext ?: false
        center.previousTrackCommand.enabled = metadata?.canGoPrevious ?: false

        val infoCenter = MPNowPlayingInfoCenter.defaultCenter()
        if (metadata == null) {
            infoCenter.nowPlayingInfo = null
        } else {
            val info = mutableMapOf<Any?, Any?>(
                MPMediaItemPropertyTitle to metadata.title,
                MPMediaItemPropertyArtist to metadata.artists.joinToString(", "),
                MPMediaItemPropertyAlbumTitle to metadata.album,
                MPMediaItemPropertyPlaybackDuration to (metadata.durationMs / 1000.0),
                MPNowPlayingInfoPropertyElapsedPlaybackTime to (metadata.positionMs / 1000.0),
                MPNowPlayingInfoPropertyPlaybackRate to (if (metadata.isPlaying) 1.0 else 0.0),
            )
            infoCenter.nowPlayingInfo = info
        }
    }
}
