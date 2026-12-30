package com.yawave.app.sync.protocol

import androidx.compose.runtime.Immutable
import com.yawave.app.audio.DjMixSettings
import kotlinx.serialization.Serializable

@Serializable
enum class OfflineRoomTransportMode {
    WIFI,
    BLE,
    REMOTE,
}

@Serializable
enum class GuestPermissionMode {
    ASK,
    ALLOW,
    DENY,
}

@Serializable
enum class GuestActionKind {
    PLAY,
    PAUSE,
    SEEK,
    SKIP_NEXT,
    SKIP_PREV,
    PLAY_TRACK,
    PLAY_NEXT,
    APPEND_QUEUE,
    SELECT_QUEUE_INDEX,
}

@Serializable
enum class GuestActionDecision {
    APPROVED,
    DENIED_BY_HOST,
    DENIED_BY_POLICY,
    EXPIRED,
    FAILED,
}

@Immutable
@Serializable
data class GuestPlaybackPermissions(
    val pausePlay: GuestPermissionMode = GuestPermissionMode.ASK,
    val seek: GuestPermissionMode = GuestPermissionMode.ASK,
    val skip: GuestPermissionMode = GuestPermissionMode.ASK,
    val queue: GuestPermissionMode = GuestPermissionMode.ASK,
) {
    fun modeFor(action: GuestActionKind): GuestPermissionMode = when (action) {
        GuestActionKind.PLAY,
        GuestActionKind.PAUSE,
        -> pausePlay
        GuestActionKind.SEEK -> seek
        GuestActionKind.SKIP_NEXT,
        GuestActionKind.SKIP_PREV,
        -> skip
        GuestActionKind.PLAY_TRACK,
        GuestActionKind.PLAY_NEXT,
        GuestActionKind.APPEND_QUEUE,
        GuestActionKind.SELECT_QUEUE_INDEX,
        -> queue
    }
}

@Serializable
data class GuestRequestedTrack(
    val trackId: String,
    val title: String,
    val artists: String,
    val albumId: String? = null,
    val albumTitle: String = "",
    val durationMs: Long = 0L,
    val cover: String? = null,
    val explicit: Boolean = false,
)

@Immutable
@Serializable
data class SyncRoomDjSettings(
    val djMix: Boolean = false,
    val djSettings: DjMixSettings = DjMixSettings(),
    val crossfade: Boolean = false,
    val crossfadeSecs: Int = 5,
)

fun effectiveOfflineRoomTransport(
    mode: OfflineRoomTransportMode,
    isMobile: Boolean,
): OfflineRoomTransportMode = if (isMobile) {
    mode
} else if (mode == OfflineRoomTransportMode.BLE) {
    OfflineRoomTransportMode.WIFI
} else {
    mode
}
