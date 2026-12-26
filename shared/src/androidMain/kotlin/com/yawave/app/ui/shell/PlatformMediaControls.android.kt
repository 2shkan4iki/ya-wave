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
import com.yawave.app.ui.state.MediaTimelineState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlin.math.roundToLong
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
    timelineFlow: StateFlow<MediaTimelineState>?,
    api: YaMusicApi?,
) {
    val context = LocalContext.current.applicationContext
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnSeekToSec by rememberUpdatedState(onSeekToSec)
    val latestMetadata by rememberUpdatedState(metadata)
    val syncTracker = remember { NowPlayingSyncTracker(driftThresholdMs = 900L) }

    var session by remember { mutableStateOf<MediaSession?>(null) }

    fun publishPlaybackState(activeSession: MediaSession, meta: PlatformMediaMetadata?) {
        val actions = PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_STOP or
            (if ((meta?.durationMs ?: 0L) > 0L) PlaybackState.ACTION_SEEK_TO else 0L) or
            (if (meta?.canGoNext == true) PlaybackState.ACTION_SKIP_TO_NEXT else 0L) or
            (if (meta?.canGoPrevious == true) PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L)

        val stateCode = when {
            meta == null -> PlaybackState.STATE_STOPPED
            !meta.isPlaying -> PlaybackState.STATE_PAUSED
            meta.isBuffering -> PlaybackState.STATE_BUFFERING
            else -> PlaybackState.STATE_PLAYING
        }
        val speed = meta?.effectivePlaybackRate() ?: 0f
        activeSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, meta?.positionMs ?: 0L, speed)
                .build(),
        )
    }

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
                        override fun onSeekTo(pos: Long) {
                            syncTracker.requestForceSync()
                            currentOnSeekToSec((pos.coerceAtLeast(0L) / 1000f))
                        }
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
        val liveTimeline = timelineFlow?.value
        val merged = metadata?.let { base ->
            if (liveTimeline != null) {
                base.copy(
                    positionMs = liveTimeline.positionSec.takeIf { it.isFinite() && it >= 0f }
                        ?.let { (it * 1000f).roundToLong() }
                        ?: 0L,
                    playbackRate = liveTimeline.playbackRate,
                    isBuffering = liveTimeline.isBuffering,
                    syncEpoch = liveTimeline.syncEpoch,
                )
            } else {
                base
            }
        }
        publishPlaybackState(activeSession, merged)
        syncTracker.recordPublished(merged)
        if (merged != null) {
            activeSession.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, merged.trackId)
                    .putString(MediaMetadata.METADATA_KEY_TITLE, merged.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, merged.artists.joinToString(", "))
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, merged.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, merged.durationMs)
                    .build(),
            )
        } else {
            activeSession.setMetadata(null)
        }
    }

    LaunchedEffect(session, timelineFlow) {
        val activeSession = session ?: return@LaunchedEffect
        val flow = timelineFlow ?: return@LaunchedEffect
        flow.collect { timeline ->
            val base = latestMetadata ?: return@collect
            val merged = base.copy(
                positionMs = timeline.positionSec.takeIf { it.isFinite() && it >= 0f }
                    ?.let { (it * 1000f).roundToLong() }
                    ?: 0L,
                playbackRate = timeline.playbackRate,
                isBuffering = timeline.isBuffering,
                syncEpoch = timeline.syncEpoch,
            )
            if (syncTracker.shouldPublish(merged)) {
                publishPlaybackState(activeSession, merged)
            }
        }
    }
}
