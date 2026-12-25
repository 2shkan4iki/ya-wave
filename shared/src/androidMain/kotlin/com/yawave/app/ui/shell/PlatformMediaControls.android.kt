package com.yawave.app.ui.shell

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.coroutines.flow.StateFlow

internal actual fun clearPlatformMediaCaches(): Int = 0

@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onSetRepeatMode: (RepeatMode) -> Unit,
    stateFlow: StateFlow<AppUiState>?,
    api: YaMusicApi?,
) {
    val context = LocalContext.current.applicationContext
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnSeekToSec by rememberUpdatedState(onSeekToSec)

    var session by remember { mutableStateOf<MediaSession?>(null) }

    DisposableEffect(context) {
        val created = runCatching {
            MediaSession(context, "YaWave").apply {
                @Suppress("DEPRECATION")
                setFlags(
                    MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
                )
                setCallback(
                    object : MediaSession.Callback() {
                        override fun onPlay() = currentOnAction(SystemMediaAction.Play, SystemMediaSource.OsMediaSession)
                        override fun onPause() = currentOnAction(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession)
                        override fun onStop() = currentOnAction(SystemMediaAction.Stop, SystemMediaSource.OsMediaSession)
                        override fun onSkipToNext() = currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession)
                        override fun onSkipToPrevious() = currentOnAction(SystemMediaAction.PrevTrack, SystemMediaSource.OsMediaSession)
                        override fun onSeekTo(pos: Long) = currentOnSeekToSec((pos.coerceAtLeast(0L) / 1000f))
                    },
                )
                isActive = true
            }
        }.getOrNull()
        session = created
        onDispose {
            runCatching {
                created?.isActive = false
                created?.release()
            }
            session = null
        }
    }

    LaunchedEffect(
        session,
        metadata?.trackId,
        metadata?.title,
        metadata?.artists,
        metadata?.album,
        metadata?.durationMs,
        metadata?.isPlaying,
        metadata?.canGoNext,
        metadata?.canGoPrevious,
    ) {
        val activeSession = session ?: return@LaunchedEffect
        val actions = PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_STOP or
            (if ((metadata?.durationMs ?: 0L) > 0L) PlaybackState.ACTION_SEEK_TO else 0L) or
            (if (metadata?.canGoNext == true) PlaybackState.ACTION_SKIP_TO_NEXT else 0L) or
            (if (metadata?.canGoPrevious == true) PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L)

        val stateCode = when {
            metadata == null -> PlaybackState.STATE_STOPPED
            metadata.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val speed = if (metadata?.isPlaying == true) 1f else 0f
        activeSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, metadata?.positionMs ?: 0L, speed)
                .build(),
        )
        if (metadata != null) {
            activeSession.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, metadata.trackId)
                    .putString(MediaMetadata.METADATA_KEY_TITLE, metadata.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, metadata.artists.joinToString(", "))
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, metadata.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, metadata.durationMs)
                    .build(),
            )
        } else {
            activeSession.setMetadata(null)
        }
    }
}
