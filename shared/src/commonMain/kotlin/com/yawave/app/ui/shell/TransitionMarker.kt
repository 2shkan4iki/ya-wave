package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.yawave.app.audio.AutoDjPlanner
import com.yawave.app.audio.DjCrossover
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.RepeatMode

private fun metadataProfileForTransition(track: Track, fallbackDurSec: Float = 180f): TrackAudioProfile {
    val trackDur = (track.durationMs / 1000f).takeIf { it.isFinite() && it > 0f } ?: fallbackDurSec
    return TrackAudioProfile.fromMetadata(
        trackId = track.id,
        durationSec = trackDur.coerceAtLeast(1f),
        energyHint = track.mood?.energy,
        r128I = track.r128I,
        fadeInStartSec = track.fadeInStartSec,
        fadeInStopSec = track.fadeInStopSec,
        fadeOutStartSec = track.fadeOutStartSec,
        fadeOutStopSec = track.fadeOutStopSec,
    )
}

/**
 * Computes the track timestamp in seconds at which the outgoing transition (crossfade or DJ mix)
 * begins for the current playback state, or `null` when no transition applies.
 */
internal fun computeTransitionStartSec(state: AppUiState): Float? {
    val player = state.player
    if (!state.crossfade && !state.djMix) return null
    if (player.trailerMode) return null
    val currentTrack = player.currentTrack ?: return null

    val dur = player.durationSec.takeIf { it.isFinite() && it > 0f } ?: (currentTrack.durationMs / 1000f)
    if (!dur.isFinite() || dur <= 0f) return null

    if (state.isSyncRoomGuest) {
        val syncedStartSec = state.syncRoomTransitionStartSec
        if (syncedStartSec != null) {
            return if (syncedStartSec.isFinite() && syncedStartSec > 0f && syncedStartSec < dur) {
                syncedStartSec
            } else {
                null
            }
        }
        if (state.syncRoomTransitionStartAuthoritative) return null
    }

    if (player.repeatMode == RepeatMode.One) return null
    if (player.queue.size <= 1 && !player.isWaveQueue) return null
    if (!player.isWaveQueue &&
        player.repeatMode != RepeatMode.All &&
        !player.shuffle &&
        player.index >= player.queue.lastIndex
    ) {
        return null
    }

    val mixOutSec: Float = if (state.djMix && state.djSettings.engineVersion == DjEngineVersion.V2) {
        val dj = state.djSettings.sanitized()
        if (dj.v2Mode == DjV2Mode.Auto) {
            if (currentTrack.isNonMusic() || dur < dj.minTrackLengthSec) return null
            state.activeDjPlan?.takeIf { it.currentTrackId == currentTrack.id }?.mixOutSec
                ?: if (state.isSyncRoomGuest) {
                    val fadeSec = dj.durationSec
                    if (fadeSec <= 0f || dur <= 3f * fadeSec) return null
                    (dur - fadeSec).coerceAtLeast(0f)
                } else {
                    return null
                }
        } else {
            if (dur < dj.minTrackLengthSec || dur <= dj.durationSec + 5f) return null
            state.activeDjPlan?.takeIf { it.currentTrackId == currentTrack.id }?.mixOutSec ?: run {
                val nextTrack = when {
                    player.index + 1 in player.queue.indices -> player.queue[player.index + 1]
                    player.repeatMode == RepeatMode.All && !player.isWaveQueue && player.queue.size > 1 -> player.queue[0]
                    player.shuffle && player.queue.size > 1 -> player.queue.firstOrNull { it.id != currentTrack.id }
                    else -> null
                }
                val curProfile = metadataProfileForTransition(currentTrack, dur)
                val nextDurSec = nextTrack?.let { (it.durationMs / 1000f).takeIf { d -> d.isFinite() && d > 0f } } ?: dur
                val nextProfile = nextTrack?.let { metadataProfileForTransition(it, nextDurSec) }
                AutoDjPlanner.resolveManualCuePoints(
                    currentDurSec = dur,
                    nextDurSec = nextDurSec,
                    currentProfile = curProfile,
                    nextProfile = nextProfile,
                    settings = dj,
                ).mixOutSec
            }
        }
    } else {
        val fadeSec = if (state.djMix) DjCrossover.DJ_DURATION_SECS else state.crossfadeSecs.toFloat()
        if (fadeSec <= 0f || dur <= 3f * fadeSec) return null
        (dur - fadeSec).coerceAtLeast(0f)
    }

    return if (mixOutSec.isFinite() && mixOutSec > 0f && mixOutSec < dur) {
        mixOutSec
    } else {
        null
    }
}

/**
 * Computes the normalized track fraction (`0.01f..0.99f`) at which the outgoing transition
 * (crossfade or DJ mix) begins for the current playback state, or `null` when no transition
 * will occur.
 */
internal fun computeTransitionStartFraction(state: AppUiState): Float? {
    val player = state.player
    val currentTrack = player.currentTrack ?: return null
    val dur = player.durationSec.takeIf { it.isFinite() && it > 0f } ?: (currentTrack.durationMs / 1000f)
    if (!dur.isFinite() || dur <= 0f) return null
    val mixOutSec = computeTransitionStartSec(state) ?: return null
    return (mixOutSec / dur).coerceIn(0.01f, 0.99f)
}

@Composable
internal fun rememberTransitionStartFraction(state: AppUiState): Float? {
    val player = state.player
    return remember(
        state.crossfade,
        state.crossfadeSecs,
        state.djMix,
        state.djSettings,
        state.activeDjPlan,
        state.isSyncRoomGuest,
        state.syncRoomTransitionStartSec,
        state.syncRoomTransitionStartAuthoritative,
        player.currentTrack,
        player.durationSec,
        player.queue,
        player.index,
        player.repeatMode,
        player.shuffle,
        player.isWaveQueue,
        player.trailerMode,
    ) {
        computeTransitionStartFraction(state)
    }
}
