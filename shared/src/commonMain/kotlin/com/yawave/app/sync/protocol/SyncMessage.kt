package com.yawave.app.sync.protocol

import com.yawave.app.sync.engine.RoomQueueState
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class TrackReadySource {
    LOCAL_CACHE,
    DOWNLOADED_FROM_HOST,
    ONLINE_STREAM,
}

@Serializable
enum class SyncTransitionCurve {
    LINEAR,
    EQUAL_POWER,
    S_CURVE,
}

@Serializable
enum class SyncEqPresetType {
    NONE,
    BASS_SWAP,
    FILTER_SWEEP,
    HYBRID_CLUB,
}

@Serializable
sealed interface SyncMessage {
    val protocolVersion: Int
    val seq: Long

    @Serializable
    @SerialName("PING")
    data class Ping(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val clientSendMonoMs: Long,
        val minCompatibleVersion: Int? = null,
        val compatibilityTag: String? = null,
        val supportedFeatures: List<String>? = null,
        val offlineMode: Boolean? = null,
        val networkAvailable: Boolean? = null,
        val sessionToken: String? = null,
    ) : SyncMessage

    @Serializable
    @SerialName("PONG")
    data class Pong(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val clientSendMonoMs: Long,
        val hostRecvMonoMs: Long,
        val hostSendMonoMs: Long,
        val minCompatibleVersion: Int? = null,
        val compatibilityTag: String? = null,
        val supportedFeatures: List<String>? = null,
        val negotiatedVersion: Int? = null,
        val negotiatedFeatures: List<String>? = null,
        val incompatibleReason: String? = null,
    ) : SyncMessage

    @Serializable
    @SerialName("LOAD_TRACK")
    data class LoadTrack(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val commandId: String,
        val trackId: String,
        val title: String,
        val artists: String,
        val durationMs: Long,
        val fileSizeBytes: Long,
        val audioExtension: String,
        val contentSha256Prefix: String? = null,
        val transferPath: String? = null,
        val startPositionMs: Long = 0L,
        val coverPath: String? = null,
        val isTransition: Boolean = false,
        val transitionDurationMs: Long = 0L,
        val transitionDjMode: Boolean = false,
        val autoPlayOnReady: Boolean = false,
    ) : SyncMessage

    @Serializable
    @SerialName("READY")
    data class Ready(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val commandId: String,
        val peerId: String,
        val trackId: String,
        val source: TrackReadySource,
        val bufferedPositionMs: Long,
    ) : SyncMessage

    @Serializable
    @SerialName("SCHEDULED_PLAY")
    data class ScheduledPlay(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val commandId: String,
        val trackId: String,
        val targetHostMonoMs: Long,
        val startPositionMs: Long,
    ) : SyncMessage

    @Serializable
    @SerialName("PAUSE")
    data class Pause(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val trackId: String,
        val positionMs: Long,
        val hostMonoMs: Long,
    ) : SyncMessage

    @Serializable
    @SerialName("SEEK")
    data class Seek(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val trackId: String,
        val targetPositionMs: Long,
        val targetHostMonoMs: Long,
        val resumeAfterSeek: Boolean,
    ) : SyncMessage

    @Serializable
    @SerialName("HEARTBEAT")
    data class Heartbeat(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val hostMonoMs: Long,
        val trackId: String,
        val positionMs: Long,
        val isPlaying: Boolean,
        val playbackRate: Float = 1.0f,
    ) : SyncMessage

    @Serializable
    @SerialName("QUEUE_SYNC")
    data class QueueSync(
        override val seq: Long,
        val queueState: RoomQueueState,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("PRELOAD_NEXT_TRACK")
    data class PreloadNextTrack(
        override val seq: Long,
        val commandId: String,
        val nextTrack: SyncTrackMetadata,
        val transitionMode: SyncTransitionMode,
        val crossfadeDurationMs: Long,
        val cueInMs: Long = 0L,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("NEXT_TRACK_READY")
    data class NextTrackReady(
        override val seq: Long,
        val commandId: String,
        val peerId: String,
        val trackId: String,
        val source: TrackReadySource,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("SCHEDULE_TRANSITION")
    data class ScheduleTransition(
        override val seq: Long,
        val commandId: String,
        val fromTrackId: String,
        val toTrackId: String,
        val transitionStartHostMonoMs: Long,
        val durationMs: Long,
        val deckACueOutMs: Long = 0L,
        val deckBCueInMs: Long = 0L,
        val deckAStartRate: Float = 1.0f,
        val deckAEndRate: Float = 1.0f,
        val deckBStartRate: Float = 1.0f,
        val deckBEndRate: Float = 1.0f,
        val incomingGainTrim: Float = 1.0f,
        val curveType: SyncTransitionCurve = SyncTransitionCurve.EQUAL_POWER,
        val eqPresetType: SyncEqPresetType = SyncEqPresetType.NONE,
        val syncTempoBpm: Float? = null,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("CANCEL_TRANSITION")
    data class CancelTransition(
        override val seq: Long,
        val commandId: String,
        val reason: String = "",
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("GUEST_ACTION_REQUEST")
    data class GuestActionRequest(
        override val seq: Long,
        val requestId: String,
        val requesterPeerId: String,
        val requesterName: String,
        val action: GuestActionKind,
        val targetPositionMs: Long? = null,
        val targetQueueIndex: Int? = null,
        val targetTrack: GuestRequestedTrack? = null,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("GUEST_ACTION_RESPONSE")
    data class GuestActionResponse(
        override val seq: Long,
        val requestId: String,
        val action: GuestActionKind,
        val decision: GuestActionDecision,
        val reason: String? = null,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("GUEST_PERMISSIONS_SYNC")
    data class GuestPermissionsSync(
        override val seq: Long,
        val permissions: GuestPlaybackPermissions,
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    ) : SyncMessage

    @Serializable
    @SerialName("PEER_STATUS")
    data class PeerStatus(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val peerId: String,
        val offlineMode: Boolean,
        val networkAvailable: Boolean,
    ) : SyncMessage {
        val canStreamOnline: Boolean
            get() = !offlineMode && networkAvailable
    }

    @Serializable
    @SerialName("DJ_SETTINGS_SYNC")
    data class DjSettingsSync(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val djSettings: SyncRoomDjSettings,
    ) : SyncMessage

    @Serializable
    @SerialName("ROOM_COMPATIBILITY_SYNC")
    data class RoomCompatibilitySync(
        override val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
        override val seq: Long,
        val hostVersion: Int,
        val hostMinCompatibleVersion: Int,
        val hostCompatibilityTag: String,
        val effectiveVersion: Int,
        val activeFeatures: List<String>,
    ) : SyncMessage

    companion object {
        const val CURRENT_PROTOCOL_VERSION: Int = OfflineRoomVersion.CURRENT_VERSION
    }
}
