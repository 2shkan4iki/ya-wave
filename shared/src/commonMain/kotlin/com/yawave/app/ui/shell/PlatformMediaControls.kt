package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.pic
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.MediaTimelineState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.StateFlow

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
    val isShuffled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val playbackRate: Float = 1f,
    val isBuffering: Boolean = false,
    val syncEpoch: Long = 0L,
)

internal fun PlatformMediaMetadata.effectivePlaybackRate(): Float =
    if (isPlaying && !isBuffering) {
        playbackRate.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f) ?: 1f
    } else {
        0f
    }

internal data class ArtworkAspectFillRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
}

internal fun calculateArtworkAspectFillRect(
    sourceWidth: Double,
    sourceHeight: Double,
    targetWidth: Double,
    targetHeight: Double,
): ArtworkAspectFillRect? {
    if (listOf(sourceWidth, sourceHeight, targetWidth, targetHeight).any { !it.isFinite() || it <= 0.0 }) {
        return null
    }

    val scale = max(targetWidth / sourceWidth, targetHeight / sourceHeight)
    val scaledWidth = sourceWidth * scale
    val scaledHeight = sourceHeight * scale
    if (!scaledWidth.isFinite() || !scaledHeight.isFinite()) return null

    val left = (targetWidth - scaledWidth) / 2.0
    val top = (targetHeight - scaledHeight) / 2.0
    return ArtworkAspectFillRect(left, top, left + scaledWidth, top + scaledHeight)
}

internal fun buildPlatformMediaMetadata(
    player: PlayerUiState,
    isLiked: Boolean = false,
    positionSecOverride: Float? = null,
    playbackRate: Float = 1f,
    isBuffering: Boolean = false,
    syncEpoch: Long = 0L,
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
    val effectivePosSec = (positionSecOverride ?: player.positionSec)
        .let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
    val safeRate = if (playbackRate.isFinite() && playbackRate > 0f) playbackRate else 1f
    return PlatformMediaMetadata(
        trackId = track.id,
        title = track.title,
        artists = artists,
        album = track.albumTitle,
        coverUrl = coverUrl,
        durationMs = track.durationMs.coerceAtLeast(0L),
        positionMs = (effectivePosSec * 1000f).roundToLong().coerceAtLeast(0L),
        isPlaying = player.isPlaying,
        canGoNext = canGoNext,
        canGoPrevious = canGoPrevious,
        isLiked = isLiked,
        isShuffled = player.shuffle,
        repeatMode = player.repeatMode,
        playbackRate = safeRate,
        isBuffering = isBuffering,
        syncEpoch = syncEpoch,
    )
}

/**
 * Tracks published Now Playing metadata and detects meaningful changes or seek drift
 * without spamming OS media center updates on regular playback position ticks.
 */
internal class NowPlayingSyncTracker(
    private val driftThresholdMs: Long = 1500L,
    private val clockMs: () -> Long = defaultMonotonicClockMs(),
) {
    internal data class PublishKey(
        val trackId: String,
        val title: String,
        val artists: List<String>,
        val album: String,
        val coverUrl: String?,
        val durationMs: Long,
        val isPlaying: Boolean,
        val canGoNext: Boolean,
        val canGoPrevious: Boolean,
        val isLiked: Boolean,
        val isShuffled: Boolean = false,
        val repeatMode: RepeatMode = RepeatMode.Off,
        val rateHundredths: Int = 100,
        val isBuffering: Boolean = false,
    )

    private var lastKey: PublishKey? = null
    private var lastPositionMs: Long = 0L
    private var lastMarkMs: Long = 0L
    private var wasPlaying: Boolean = false
    private var lastEffectiveRate: Float = 0f
    private var lastSyncEpoch: Long = 0L
    private var forceNextSync: Boolean = false
    private var hasPublishedNull: Boolean = false

    fun requestForceSync() {
        forceNextSync = true
    }

    fun shouldPublish(metadata: PlatformMediaMetadata?): Boolean {
        if (metadata == null) {
            val changed = lastKey != null || !hasPublishedNull
            lastKey = null
            wasPlaying = false
            lastEffectiveRate = 0f
            lastSyncEpoch = 0L
            forceNextSync = false
            hasPublishedNull = true
            return changed
        }

        hasPublishedNull = false
        val nowMs = clockMs()
        val key = metadata.toPublishKey()
        val effectiveRate = metadata.effectivePlaybackRate()

        if (key != lastKey) {
            lastKey = key
            lastPositionMs = metadata.positionMs
            lastMarkMs = nowMs
            wasPlaying = metadata.isPlaying
            lastEffectiveRate = effectiveRate
            lastSyncEpoch = metadata.syncEpoch
            forceNextSync = false
            return true
        }

        val elapsedSinceLastMs = if (lastEffectiveRate > 0f) (nowMs - lastMarkMs).coerceAtLeast(0L) else 0L
        val expectedMs = lastPositionMs + (elapsedSinceLastMs * lastEffectiveRate.toDouble()).roundToLong()
        if (forceNextSync ||
            metadata.syncEpoch != lastSyncEpoch ||
            abs(metadata.positionMs - expectedMs) > driftThresholdMs
        ) {
            forceNextSync = false
            lastPositionMs = metadata.positionMs
            lastMarkMs = nowMs
            lastEffectiveRate = effectiveRate
            lastSyncEpoch = metadata.syncEpoch
            return true
        }

        return false
    }

    fun recordPublished(metadata: PlatformMediaMetadata?) {
        if (metadata == null) {
            lastKey = null
            wasPlaying = false
            lastEffectiveRate = 0f
            lastSyncEpoch = 0L
            forceNextSync = false
            hasPublishedNull = true
        } else {
            lastKey = metadata.toPublishKey()
            lastPositionMs = metadata.positionMs
            lastMarkMs = clockMs()
            wasPlaying = metadata.isPlaying
            lastEffectiveRate = metadata.effectivePlaybackRate()
            lastSyncEpoch = metadata.syncEpoch
            forceNextSync = false
            hasPublishedNull = false
        }
    }

    companion object {
        private fun defaultMonotonicClockMs(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}

internal fun PlatformMediaMetadata.toPublishKey(): NowPlayingSyncTracker.PublishKey =
    NowPlayingSyncTracker.PublishKey(
        trackId = trackId,
        title = title,
        artists = artists,
        album = album,
        coverUrl = coverUrl,
        durationMs = durationMs,
        isPlaying = isPlaying,
        canGoNext = canGoNext,
        canGoPrevious = canGoPrevious,
        isLiked = isLiked,
        isShuffled = isShuffled,
        repeatMode = repeatMode,
        rateHundredths = (effectivePlaybackRate() * 100f).roundToInt(),
        isBuffering = isBuffering,
    )

/**
 * System media controls and OS global media key bindings.
 */
@Composable
internal expect fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit = {},
    onToggleLike: () -> Unit = {},
    onSetShuffle: (Boolean) -> Unit = {},
    onSetRepeatMode: (RepeatMode) -> Unit = {},
    stateFlow: StateFlow<AppUiState>? = null,
    timelineFlow: StateFlow<MediaTimelineState>? = null,
    api: YaMusicApi? = null,
)

/**
 * Clears platform-specific media/artwork disk caches (e.g., iOS lock-screen animated artwork and cover caches).
 */
internal expect fun clearPlatformMediaCaches(): Int
