package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.ui.state.ActiveMixVisual

private fun smoothstep01(u: Float): Float {
    val c = u.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

private fun easeOutQuad01(u: Float): Float {
    val c = u.coerceIn(0f, 1f)
    val inv = 1f - c
    return 1f - inv * inv
}

/**
 * Shapes normalized linear crossfade progress `[0f, 1f]` into a monotonic cover-transition
 * curve matching the acoustic character of the active mix style.
 */
internal fun shapeMixCoverTransitionProgress(
    rawProgress: Float,
    isDjMix: Boolean,
    djStyle: DjTransitionStyle?,
): Float {
    if (rawProgress.isNaN() || rawProgress <= 0f) return 0f
    if (rawProgress >= 1f) return 1f
    val t = rawProgress.coerceIn(0f, 1f)
    if (!isDjMix) {
        return smoothstep01(t)
    }
    return when (djStyle) {
        DjTransitionStyle.DropSlam -> when {
            t < 0.48f -> 0.18f * smoothstep01(t / 0.48f)
            t < 0.82f -> 0.18f + 0.76f * smoothstep01((t - 0.48f) / 0.34f)
            else -> 0.94f + 0.06f * easeOutQuad01((t - 0.82f) / 0.18f)
        }
        DjTransitionStyle.BassSwap -> when {
            t < 0.32f -> 0.22f * smoothstep01(t / 0.32f)
            t < 0.72f -> 0.22f + 0.66f * smoothstep01((t - 0.32f) / 0.40f)
            else -> 0.88f + 0.12f * easeOutQuad01((t - 0.72f) / 0.28f)
        }
        DjTransitionStyle.VinylBrake -> when {
            t < 0.50f -> 0.45f * easeOutQuad01(t / 0.50f)
            else -> 0.45f + 0.55f * smoothstep01((t - 0.50f) / 0.50f)
        }
        DjTransitionStyle.FilterSweep,
        DjTransitionStyle.EchoWash,
        DjTransitionStyle.VocalDuck,
        DjTransitionStyle.HybridClub,
        null,
        -> mixWavefrontPosition(t)
    }.coerceIn(0f, 1f)
}

/**
 * Computes the shaped live audio-mix transition progress for the active incoming track,
 * preferring live DSP crossfade telemetry over wall-clock fallback when available.
 * Returns `null` when mix-synced animation is disabled, paused, inactive, still in lead-in,
 * or belongs to a different track.
 */
internal fun computeMixSyncedTransitionProgress(
    activeMix: ActiveMixVisual?,
    currentTrackId: String?,
    nowMs: Long,
    dspActive: Boolean,
    dspProgress: Float,
    enabled: Boolean,
    isPlaying: Boolean = true,
): Float? {
    if (!enabled || !isPlaying || activeMix == null || activeMix.isLeadIn) return null
    if (activeMix.incomingTrackId.isNotEmpty() &&
        currentTrackId != null &&
        activeMix.incomingTrackId != currentTrackId
    ) {
        return null
    }
    val dur = activeMix.crossfadeDurationMs.takeIf { it > 0L } ?: activeMix.durationMs.coerceAtLeast(1L)
    val wall = ((nowMs - activeMix.crossfadeStartedAtMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    val rawProgress = if (dspActive && dspProgress.isFinite()) {
        dspProgress.coerceIn(0f, 1f)
    } else {
        wall
    }
    return shapeMixCoverTransitionProgress(rawProgress, activeMix.isDjMix, activeMix.djStyle)
}

/**
 * Tracks live monotonic transition progress `[0f, 1f]` synchronized with the active
 * audio crossfade/DJ mix for [currentTrackId]. Emits `null` when paused or when no
 * matching non-lead-in mix is active so transitions finish cleanly instead of freezing.
 */
@Composable
internal fun rememberMixSyncedTransitionProgress(
    activeMix: ActiveMixVisual?,
    currentTrackId: String?,
    isPlaying: Boolean,
    enabled: Boolean,
): State<Float?> {
    val state = remember { mutableStateOf<Float?>(null) }
    val tracker = remember {
        object {
            var lastMixId: Long = Long.MIN_VALUE
            var maxProgressForMix: Float = 0f
        }
    }
    val matchesMix = enabled &&
        isPlaying &&
        activeMix != null &&
        !activeMix.isLeadIn &&
        (activeMix.incomingTrackId.isEmpty() || activeMix.incomingTrackId == currentTrackId)

    val latestActiveMix by rememberUpdatedState(activeMix)
    val latestTrackId by rememberUpdatedState(currentTrackId)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestIsPlaying by rememberUpdatedState(isPlaying)

    fun evaluateMonotonic(
        mix: ActiveMixVisual?,
        trackId: String?,
        isEnabled: Boolean,
        playing: Boolean,
    ): Float? {
        val shaped = computeMixSyncedTransitionProgress(
            activeMix = mix,
            currentTrackId = trackId,
            nowMs = currentEpochMillis(),
            dspActive = DjTelemetryBus.isTransitionActive,
            dspProgress = DjTelemetryBus.transitionProgress,
            enabled = isEnabled,
            isPlaying = playing,
        ) ?: return null
        if (mix == null) return null
        if (mix.id != tracker.lastMixId) {
            tracker.lastMixId = mix.id
            tracker.maxProgressForMix = shaped
        } else if (shaped > tracker.maxProgressForMix) {
            tracker.maxProgressForMix = shaped
        }
        return tracker.maxProgressForMix
    }

    val mixId = activeMix?.id
    val mixIsLeadIn = activeMix?.isLeadIn ?: true
    remember(mixId, mixIsLeadIn, currentTrackId, isPlaying, enabled) {
        if (!matchesMix) {
            if (state.value != null) {
                state.value = null
            }
            if (activeMix == null) {
                tracker.lastMixId = Long.MIN_VALUE
                tracker.maxProgressForMix = 0f
            }
        } else {
            val initial = evaluateMonotonic(activeMix, currentTrackId, enabled, isPlaying)
            if (state.value != initial) {
                state.value = initial
            }
        }
        true
    }

    LaunchedEffect(mixId, mixIsLeadIn, currentTrackId, isPlaying, enabled) {
        if (!matchesMix) {
            state.value = null
            return@LaunchedEffect
        }
        val first = evaluateMonotonic(latestActiveMix, latestTrackId, latestEnabled, latestIsPlaying)
        state.value = first
        if (first == null || first >= 1f) {
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos {
                state.value = evaluateMonotonic(latestActiveMix, latestTrackId, latestEnabled, latestIsPlaying)
            }
            val current = state.value
            if (current == null || current >= 1f) break
        }
    }

    return state
}
