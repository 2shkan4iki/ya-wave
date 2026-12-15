package com.yawave.app.sync.ui

import androidx.compose.runtime.Immutable
import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.transport.TransportKind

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
    val rttMs: Long = 0L,
    val driftMs: Long = 0L,
    val playbackRate: Float = 1.0f,
    val bluetoothLatencyOffsetMs: Long = 0L,
    val trackTransferProgress: Float? = null,
    val currentTrackTitle: String? = null,
    val currentTrack: SyncTrackMetadata? = null,
    val upcomingTracks: List<SyncTrackMetadata> = emptyList(),
    val transitionMode: SyncTransitionMode = SyncTransitionMode.NONE,
    val crossfadeDurationMs: Long = 0L,
    val playbackPositionMs: Long = 0L,
    val playbackDurationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isTransitionActive: Boolean = false,
    val inviteUri: String? = null,
    val wifiQrPayload: String? = null,
    val hostEndpointLabel: String? = null,
    val pendingManualWifi: PendingManualWifiUi? = null,
    val nearbyHosts: List<MdnsServiceInfo> = emptyList(),
    val isDiscoveringHosts: Boolean = false,
    val canStartHotspot: Boolean = false,
    val canUseBle: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
)
