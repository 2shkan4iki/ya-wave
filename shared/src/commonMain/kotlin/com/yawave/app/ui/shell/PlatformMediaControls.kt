package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import com.yawave.app.network.model.pic
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlin.math.roundToLong
import kotlin.time.TimeSource

internal enum class SystemMediaSource {
    ComposeKey,
    AwtKey,
    OsMediaSession,
}

internal class SystemMediaActionDeduplicator(
    private val minCrossSourceIntervalMs: Long = 120L,
    private val clockMs: () -> Long = defaultMonotonicClockMs(),
) {
    private enum class ActionGroup {
        PlaybackState,
        NextTrack,
        PrevTrack,
    }

    private var lastSource: SystemMediaSource? = null
    private var lastGroup: ActionGroup? = null
    private var lastTimeMs: Long = Long.MIN_VALUE

    private fun groupOf(action: SystemMediaAction): ActionGroup = when (action) {
        SystemMediaAction.PlayPause,
        SystemMediaAction.Play,
        SystemMediaAction.Pause,
        SystemMediaAction.Stop,
        -> ActionGroup.PlaybackState
        SystemMediaAction.NextTrack -> ActionGroup.NextTrack
        SystemMediaAction.PrevTrack -> ActionGroup.PrevTrack
    }

    fun shouldHandle(action: SystemMediaAction, source: SystemMediaSource): Boolean {
        val now = clockMs()
        val group = groupOf(action)
        val prevSource = lastSource
        val prevGroup = lastGroup
        if (prevSource != null &&
            prevSource != source &&
            prevGroup == group &&
            lastTimeMs != Long.MIN_VALUE &&
            (now - lastTimeMs) in 0 until minCrossSourceIntervalMs
        ) {
            return false
        }
        lastSource = source
        lastGroup = group
        lastTimeMs = now
        return true
    }

    companion object {
        private fun defaultMonotonicClockMs(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}

internal data class PlatformMediaMetadata(
    val trackId: String,
    val title: String,
    val artists: List<String>,
    val album: String,
    val coverUrl: String?,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val canGoNext: Boolean,
    val canGoPrevious: Boolean,
    val isLiked: Boolean = false,
)

internal fun buildPlatformMediaMetadata(
    player: PlayerUiState,
    isLiked: Boolean = false,
): PlatformMediaMetadata? {
    val track = player.currentTrack ?: return null

    val artists = when {
        track.artistList.isNotEmpty() -> track.artistList.mapNotNull { it.name.takeIf(String::isNotBlank) }
        track.artists.isNotBlank() -> listOf(track.artists)
        else -> emptyList()
    }
    val coverUrl = track.cover
        ?.takeIf { it.isNotBlank() }
        ?.let { raw ->
            if (raw.contains("%%") || (!raw.startsWith("http://") && !raw.startsWith("https://"))) {
                pic(raw, 400)
            } else {
                raw
            }
        }
    val hasQueue = player.queue.isNotEmpty()
    val canGoNext = hasQueue && (
        player.isWaveQueue ||
            player.repeatMode != RepeatMode.Off ||
            (player.shuffle && player.queue.size > 1) ||
            player.index + 1 < player.queue.size
        )
    val canGoPrevious = hasQueue
    return PlatformMediaMetadata(
        trackId = track.id,
        title = track.title,
        artists = artists,
        album = track.albumTitle,
        coverUrl = coverUrl,
        durationMs = track.durationMs.coerceAtLeast(0L),
        positionMs = (player.positionSec * 1000f).roundToLong().coerceAtLeast(0L),
        isPlaying = player.isPlaying,
        canGoNext = canGoNext,
        canGoPrevious = canGoPrevious,
        isLiked = isLiked,
    )
}

/**
 * System media controls and OS global media key bindings.
 */
@Composable
internal expect fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit = {},
    onToggleLike: () -> Unit = {},
)
