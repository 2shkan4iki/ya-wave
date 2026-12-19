package com.yawave.app.sync.engine

import androidx.compose.runtime.Immutable
import com.yawave.app.sync.clock.ClockSyncSnapshot
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import kotlinx.serialization.Serializable

@Serializable
enum class SyncTransitionMode {
    NONE,
    CROSSFADE,
    DJ_MIX,
}

enum class SyncRole {
    HOST,
    GUEST,
}

enum class SyncSessionPhase {
    IDLE,
    CONNECTING,
    SYNCING_CLOCK,
    LOADING_TRACK,
    READY,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
}

sealed interface DriftCorrectionAction {
    data object None : DriftCorrectionAction
    data class AdjustRate(val rate: Float) : DriftCorrectionAction
    data class HardSeek(val targetPositionMs: Long) : DriftCorrectionAction
}

@Serializable
data class SyncTrackMetadata(
    val trackId: String,
    val title: String,
    val artists: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val audioExtension: String,
    val contentSha256Prefix: String? = null,
    val transferPath: String? = null,
    val coverUrlOrLocalPath: String? = null,
    val bpm: Float? = null,
    val introSkipMs: Long? = null,
    val outroCrossfadeMs: Long? = null,
    val coverColorRgb: Int? = null,
)

@Serializable
data class RoomQueueState(
    val currentTrack: SyncTrackMetadata? = null,
    val upcomingTracks: List<SyncTrackMetadata> = emptyList(),
    val transitionMode: SyncTransitionMode = SyncTransitionMode.NONE,
    val crossfadeDurationMs: Long = 0L,
    val transitionStartSec: Float? = null,
    val isWaveQueue: Boolean = false,
)

@Immutable
data class SyncGuestTransitionEvent(
    val eventId: Long,
    val fromTrackId: String?,
    val toTrackId: String,
    val durationMs: Long,
    val isDjMode: Boolean,
)

data class ResolvedSyncTrack(
    val localUrlOrPath: String,
    val source: TrackReadySource,
    val expectFlac: Boolean = false,
    val userAgent: String = "",
)

interface SyncTrackResolver {
    suspend fun resolveTrack(
        track: SyncTrackMetadata,
        role: SyncRole,
    ): ResolvedSyncTrack
}

data class RoomSyncState(
    val role: SyncRole? = null,
    val phase: SyncSessionPhase = SyncSessionPhase.IDLE,
    val transportKind: TransportKind? = null,
    val transportState: TransportConnectionState = TransportConnectionState.Disconnected,
    val currentTrack: SyncTrackMetadata? = null,
    val activeTrackSource: TrackReadySource? = null,
    val readyPeerIds: Set<String> = emptySet(),
    val clockSync: ClockSyncSnapshot = ClockSyncSnapshot(),
    val lastDriftMs: Long = 0L,
    val currentPlaybackRate: Float = 1.0f,
    val lastCorrectionAction: DriftCorrectionAction = DriftCorrectionAction.None,
    val bluetoothLatencyOffsetMs: Long = 0L,
    val isTransitionActive: Boolean = false,
    val activeTransitionEvent: SyncGuestTransitionEvent? = null,
    val preloadedNextTrackId: String? = null,
    val nextTrackReadyPeers: Set<String> = emptySet(),
    val compatibility: RoomNegotiatedCompatibility = RoomNegotiatedCompatibility(),
    val errorMessage: String? = null,
)
