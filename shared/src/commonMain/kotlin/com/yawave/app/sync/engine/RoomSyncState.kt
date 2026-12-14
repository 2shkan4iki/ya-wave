package com.yawave.app.sync.engine

import com.yawave.app.sync.clock.ClockSyncSnapshot
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind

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

data class SyncTrackMetadata(
    val trackId: String,
    val title: String,
    val artists: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val audioExtension: String,
    val contentSha256Prefix: String? = null,
    val transferPath: String? = null,
)

data class ResolvedSyncTrack(
    val localUrlOrPath: String,
    val source: TrackReadySource,
    val expectFlac: Boolean = false,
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
    val readyPeerIds: Set<String> = emptySet(),
    val clockSync: ClockSyncSnapshot = ClockSyncSnapshot(),
    val lastDriftMs: Long = 0L,
    val currentPlaybackRate: Float = 1.0f,
    val lastCorrectionAction: DriftCorrectionAction = DriftCorrectionAction.None,
    val bluetoothLatencyOffsetMs: Long = 0L,
    val errorMessage: String? = null,
)
