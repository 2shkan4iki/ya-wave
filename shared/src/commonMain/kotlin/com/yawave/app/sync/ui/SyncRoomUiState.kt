package com.yawave.app.sync.ui

import androidx.compose.runtime.Immutable
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.engine.SyncGuestTransitionEvent
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.TransportKind

@Immutable
data class PendingGuestActionRequestUi(
    val requestId: String,
    val senderPeerId: String,
    val requesterName: String,
    val action: GuestActionKind,
    val targetPositionMs: Long? = null,
    val targetQueueIndex: Int? = null,
    val targetTrack: GuestRequestedTrack? = null,
    val receivedAtMs: Long,
)

@Immutable
data class HostApprovedGuestAction(
    val requestId: String,
    val senderPeerId: String,
    val requesterName: String,
    val action: GuestActionKind,
    val targetPositionMs: Long? = null,
    val targetQueueIndex: Int? = null,
    val targetTrack: GuestRequestedTrack? = null,
)

@Immutable
data class GuestActionFeedback(
    val requestId: String,
    val action: GuestActionKind,
    val decision: GuestActionDecision,
    val reason: String? = null,
    val targetTrackTitle: String? = null,
)

@Immutable
data class PendingManualWifiUi(
    val wifiQrPayload: String,
    val ssid: String?,
    val passphrase: String?,
    val reason: HotspotFallbackReason,
    val invite: SyncInvitePayload,
)

@Immutable
data class SyncRoomUiState(
    val isActive: Boolean = false,
    val role: SyncRole? = null,
    val roomId: String? = null,
    val phase: SyncSessionPhase = SyncSessionPhase.IDLE,
    val transportKind: TransportKind? = null,
    val connectedPeers: Int = 0,
    val clockOffsetMs: Long = 0L,
    val clockJitterMs: Long = 0L,
    val rttMs: Long = 0L,
    val driftMs: Long = 0L,
    val playbackRate: Float = 1.0f,
    val bluetoothLatencyOffsetMs: Long = 0L,
    val trackTransferProgress: Float? = null,
    val currentTrackTitle: String? = null,
    val currentTrack: SyncTrackMetadata? = null,
    val activeTrackSource: TrackReadySource? = null,
    val upcomingTracks: List<SyncTrackMetadata> = emptyList(),
    val transitionMode: SyncTransitionMode = SyncTransitionMode.NONE,
    val crossfadeDurationMs: Long = 0L,
    val playbackPositionMs: Long = 0L,
    val playbackDurationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isTransitionActive: Boolean = false,
    val hostTransitionStartSec: Float? = null,
    val hostTransitionStartAuthoritative: Boolean = false,
    val hostIsWaveQueue: Boolean = false,
    val activeTransitionEvent: SyncGuestTransitionEvent? = null,
    val inviteUri: String? = null,
    val wifiQrPayload: String? = null,
    val roomPin: String? = null,
    val isVerifyingPin: Boolean = false,
    val remoteJoinCode: String? = null,
    val isJoiningByCode: Boolean = false,
    val hostEndpointLabel: String? = null,
    val pendingManualWifi: PendingManualWifiUi? = null,
    val nearbyHosts: List<MdnsServiceInfo> = emptyList(),
    val isDiscoveringHosts: Boolean = false,
    val canStartHotspot: Boolean = false,
    val canUseBle: Boolean = false,
    val featureEnabled: Boolean = false,
    val effectiveGuestPermissions: GuestPlaybackPermissions = GuestPlaybackPermissions(),
    val activeRoomDjSettings: SyncRoomDjSettings? = null,
    val allDevicesOnline: Boolean = false,
    val compatibility: RoomNegotiatedCompatibility = RoomNegotiatedCompatibility(),
    val errorMessage: String? = null,
    val errorRequiresSettings: Boolean = false,
    val statusMessage: String? = null,
)
