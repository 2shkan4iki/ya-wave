package com.yawave.app.network.ynison

// ---------- Enums ----------

enum class YnisonDeviceType(val wireName: String, val wireCode: Int) {
    UNSPECIFIED("UNSPECIFIED", 0),
    WEB("WEB", 1),
    ANDROID("ANDROID", 2),
    IOS("IOS", 3),
    SMART_SPEAKER("SMART_SPEAKER", 4),
    WEB_TV("WEB_TV", 5),
    ANDROID_TV("ANDROID_TV", 6),
    APPLE_TV("APPLE_TV", 7),
    ANDROID_WEAR("ANDROID_WEAR", 8),
    WEB_DESKTOP("WEB_DESKTOP", 9),
    UNRECOGNIZED("UNRECOGNIZED", -1);

    companion object {
        fun fromWire(raw: String?): YnisonDeviceType {
            if (raw.isNullOrBlank()) return UNSPECIFIED
            val trimmed = raw.trim()
            trimmed.toIntOrNull()?.let { return fromCode(it) }
            return entries.firstOrNull { it.wireName.equals(trimmed, ignoreCase = true) } ?: UNRECOGNIZED
        }

        fun fromCode(code: Int): YnisonDeviceType =
            entries.firstOrNull { it.wireCode == code } ?: UNRECOGNIZED
    }
}

enum class YnisonConnectionType(val wireName: String) {
    UNSPECIFIED_TYPE("UNSPECIFIED_TYPE"),
    STANDARD("STANDARD"),
    PRIVATE_GROUP("PRIVATE_GROUP"),
    SPECTATOR("SPECTATOR");

    companion object {
        fun fromWire(raw: String?): YnisonConnectionType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: UNSPECIFIED_TYPE
    }
}

enum class YnisonRepeatMode(val wireName: String) {
    REPEAT_MODE_NONE_BY_DEFAULT("REPEAT_MODE_NONE_BY_DEFAULT"),
    REPEAT_MODE_ONE("REPEAT_MODE_ONE"),
    REPEAT_MODE_ALL("REPEAT_MODE_ALL");

    companion object {
        fun fromWire(raw: String?): YnisonRepeatMode = when (raw?.trim()?.uppercase()) {
            "REPEAT_MODE_ONE", "ONE" -> REPEAT_MODE_ONE
            "REPEAT_MODE_ALL", "ALL" -> REPEAT_MODE_ALL
            else -> REPEAT_MODE_NONE_BY_DEFAULT
        }
    }
}

enum class YnisonShuffleMode(val wireName: String) {
    SHUFFLE_MODE_OFF_BY_DEFAULT("SHUFFLE_MODE_OFF_BY_DEFAULT"),
    SHUFFLE_MODE_ON("SHUFFLE_MODE_ON");

    companion object {
        fun fromWire(raw: String?): YnisonShuffleMode = when (raw?.trim()?.uppercase()) {
            "SHUFFLE_MODE_ON", "ON" -> SHUFFLE_MODE_ON
            else -> SHUFFLE_MODE_OFF_BY_DEFAULT
        }
    }
}

enum class YnisonEntityContext(val wireName: String) {
    BASED_ON_ENTITY_BY_DEFAULT("BASED_ON_ENTITY_BY_DEFAULT"),
    USER_TRACKS("USER_TRACKS"),
    DOWNLOADED_TRACKS("DOWNLOADED_TRACKS"),
    SEARCH("SEARCH"),
    MUSIC_HISTORY("MUSIC_HISTORY"),
    MUSIC_HISTORY_SEARCH("MUSIC_HISTORY_SEARCH"),
    ARTIST_MY_COLLECTION("ARTIST_MY_COLLECTION"),
    ARTIST_FAMILIAR_FROM_WAVE("ARTIST_FAMILIAR_FROM_WAVE"),
    SIMILAR_TRACKS("SIMILAR_TRACKS");

    companion object {
        fun fromWire(raw: String?): YnisonEntityContext =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: BASED_ON_ENTITY_BY_DEFAULT
    }
}

enum class YnisonAlbumType(val wireName: String) {
    ALBUM_TYPE_UNKNOWN("ALBUM_TYPE_UNKNOWN"),
    ALBUM_TYPE_SINGLE("ALBUM_TYPE_SINGLE"),
    ALBUM_TYPE_COMPILATION("ALBUM_TYPE_COMPILATION"),
    ALBUM_TYPE_PODCAST("ALBUM_TYPE_PODCAST"),
    ALBUM_TYPE_FAIRY_TALE("ALBUM_TYPE_FAIRY_TALE"),
    ALBUM_TYPE_AUDIOBOOK("ALBUM_TYPE_AUDIOBOOK"),
    ALBUM_TYPE_VIDEO_SINGLE("ALBUM_TYPE_VIDEO_SINGLE"),
    ALBUM_TYPE_VIDEO_ALBUM("ALBUM_TYPE_VIDEO_ALBUM"),
    ALBUM_TYPE_RADIO("ALBUM_TYPE_RADIO"),
    ALBUM_TYPE_ASMR("ALBUM_TYPE_ASMR"),
    ALBUM_TYPE_NOISE("ALBUM_TYPE_NOISE");

    companion object {
        fun fromWire(raw: String?): YnisonAlbumType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: ALBUM_TYPE_UNKNOWN
    }
}

enum class YnisonSourceType(val wireName: String) {
    ONLINE_BY_DEFAULT("ONLINE_BY_DEFAULT"),
    OFFLINE("OFFLINE");

    companion object {
        fun fromWire(raw: String?): YnisonSourceType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: ONLINE_BY_DEFAULT
    }
}

enum class YnisonActivityInterception(val wireName: String) {
    DO_NOT_INTERCEPT_BY_DEFAULT("DO_NOT_INTERCEPT_BY_DEFAULT"),
    INTERCEPT_IF_NO_ONE_ACTIVE("INTERCEPT_IF_NO_ONE_ACTIVE"),
    INTERCEPT_EAGER("INTERCEPT_EAGER");

    companion object {
        fun fromWire(raw: String?): YnisonActivityInterception =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: DO_NOT_INTERCEPT_BY_DEFAULT
    }
}

enum class YnisonRecommendationType(val wireName: String) {
    UNSPECIFIED("UNSPECIFIED"),
    RECOMMENDED("RECOMMENDED"),
    ON_DEMAND("ON_DEMAND"),
    SEARCH("SEARCH"),
    ARTIST("ARTIST"),
    OWN("OWN"),
    EDITORIAL_CHOICE("EDITORIAL_CHOICE");

    companion object {
        fun fromWire(raw: String?): YnisonRecommendationType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: UNSPECIFIED
    }
}

enum class WaveStartType(val wireName: String) {
    UNSPECIFIED("UNSPECIFIED"),
    START_FROM_INDEX("START_FROM_INDEX"),
    START_FROM_LAST_PLAYABLE("START_FROM_LAST_PLAYABLE"),
    START_FROM_RECOMMENDED_TRACK("START_FROM_RECOMMENDED_TRACK");

    companion object {
        fun fromWire(raw: String?): WaveStartType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: UNSPECIFIED
    }
}

// ---------- Core State Models ----------

data class YnisonKeepAliveParams(
    val keepAliveTimeSeconds: Int = 20,
    val keepAliveTimeoutSeconds: Int = 20,
)

data class YnisonRedirectResponse(
    val host: String,
    val redirectTicket: String,
    val sessionId: Long,
    val keepAliveParams: YnisonKeepAliveParams = YnisonKeepAliveParams(),
)

data class YnisonDeviceProfile(
    val deviceId: String,
    val title: String,
    val type: YnisonDeviceType,
    val appName: String = "YaWave",
    val appVersion: String = "1.0.0",
    val canBePlayer: Boolean = true,
    val canBeRemoteController: Boolean = true,
    val canBeVolumeControlled: Boolean = true,
    val connectionType: YnisonConnectionType = YnisonConnectionType.STANDARD,
)

data class YnisonDeviceInfo(
    val deviceId: String,
    val title: String,
    val type: YnisonDeviceType,
    val appName: String,
    val appVersion: String,
)

data class YnisonDeviceCapabilities(
    val canBePlayer: Boolean,
    val canBeRemoteController: Boolean,
    val canBeVolumeControlled: Boolean,
)

data class YnisonDevice(
    val info: YnisonDeviceInfo,
    val capabilities: YnisonDeviceCapabilities,
    val volume: Double,
    val sessionId: Long = 0L,
    val isOffline: Boolean = false,
)

data class YnisonStateVersion(
    val revision: String,
    val actionTimestampMs: Long,
)

data class YnisonPlayingStatus(
    val progressMs: Long,
    val durationMs: Long,
    val paused: Boolean,
    val playbackSpeed: Double = 1.0,
)

data class YnisonPlayerOptions(
    val repeatMode: YnisonRepeatMode = YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT,
    val shuffleIndices: List<Int>? = null,
)

data class YnisonFallbackMeta(
    val title: String = "",
    val coverUrl: String? = null,
)

data class YnisonAnalyticsContext(
    val from: String = "yawave",
    val navigationId: String? = null,
    val playbackActionId: String? = null,
)

data class YnisonTrackRef(
    val id: String,
    val albumId: String? = null,
)

data class YnisonTrackPlayable(
    val track: YnisonTrackRef,
    val batchId: String? = null,
    val trackSourceKey: Int = 0,
)

sealed interface YnisonPhonotekaEntity {
    data class Artist(val id: String) : YnisonPhonotekaEntity
    data class Playlist(val id: String, val filter: String? = null) : YnisonPhonotekaEntity
    data class Album(
        val id: String,
        val type: YnisonAlbumType = YnisonAlbumType.ALBUM_TYPE_UNKNOWN,
    ) : YnisonPhonotekaEntity
    data class SourceTrack(val id: String, val title: String = "") : YnisonPhonotekaEntity
}

sealed interface YnisonTrackSource {
    data class WaveSource(
        val seeds: List<String>,
        val sourceType: YnisonSourceType = YnisonSourceType.ONLINE_BY_DEFAULT,
        val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonTrackSource

    data class PhonotekaSource(
        val entity: YnisonPhonotekaEntity,
        val entityContext: YnisonEntityContext = YnisonEntityContext.BASED_ON_ENTITY_BY_DEFAULT,
        val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonTrackSource
}

data class YnisonTrackSourceEntry(
    val key: Int,
    val source: YnisonTrackSource,
)

data class YnisonWaveEntity(
    val sessionId: String,
    val seeds: List<String>,
    val nextRecommendedPlayable: YnisonTrackPlayable? = null,
)

sealed interface YnisonQueue {
    val analyticsContext: YnisonAnalyticsContext

    data object EmptyQueue : YnisonQueue {
        override val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext()
    }

    data class WaveQueue(
        val currentPlayableIndex: Int,
        val livePlayableIndex: Int,
        val playableList: List<YnisonTrackPlayable>,
        val waveEntity: YnisonWaveEntity? = null,
        val trackSources: List<YnisonTrackSourceEntry> = emptyList(),
        override val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonQueue

    data class GenerativeQueue(
        val id: String,
        val playableId: String,
        override val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonQueue

    data class FmRadioQueue(
        val id: String,
        val playableId: String,
        override val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonQueue

    data class VideoWaveQueue(
        val id: String,
        val currentPlayableIndex: Int,
        val clipIds: List<String>,
        override val analyticsContext: YnisonAnalyticsContext = YnisonAnalyticsContext(),
    ) : YnisonQueue
}

data class YnisonPlayerState(
    val playingStatus: YnisonPlayingStatus,
    val queue: YnisonQueue,
    val options: YnisonPlayerOptions = YnisonPlayerOptions(),
    val fallbackMeta: YnisonFallbackMeta = YnisonFallbackMeta(),
)

data class YnisonPlayerStateSnapshot(
    val state: YnisonPlayerState,
    val version: YnisonStateVersion,
)

data class YnisonFullState(
    val playerState: YnisonPlayerStateSnapshot,
    val devices: List<YnisonDevice>,
    val activeDeviceId: String?,
)

// ---------- Commands & Requests ----------

data class PhonotekaStartOptions(
    val startTrackId: String? = null,
    val startIndex: Int? = null,
    val shuffle: Boolean = false,
    val repeatMode: YnisonRepeatMode = YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT,
    val entityContext: YnisonEntityContext = YnisonEntityContext.BASED_ON_ENTITY_BY_DEFAULT,
)

sealed interface YnisonPlaybackStartRequest {
    data class PlayAlbum(
        val albumId: String,
        val albumType: YnisonAlbumType = YnisonAlbumType.ALBUM_TYPE_UNKNOWN,
        val options: PhonotekaStartOptions = PhonotekaStartOptions(),
    ) : YnisonPlaybackStartRequest

    data class PlayPlaylist(
        val playlistId: String,
        val filter: String? = null,
        val options: PhonotekaStartOptions = PhonotekaStartOptions(),
    ) : YnisonPlaybackStartRequest

    data class PlayArtist(
        val artistId: String,
        val options: PhonotekaStartOptions = PhonotekaStartOptions(),
    ) : YnisonPlaybackStartRequest

    data class PlayWave(
        val seeds: List<String>,
        val sessionId: String? = null,
        val startTrackId: String? = null,
        val startType: WaveStartType = WaveStartType.UNSPECIFIED,
    ) : YnisonPlaybackStartRequest

    data class PlayGenerative(val id: String) : YnisonPlaybackStartRequest

    data class PlayVideoClips(
        val clipIds: List<String>,
        val startIndex: Int = 0,
    ) : YnisonPlaybackStartRequest

    data class PlayFmRadio(val id: String) : YnisonPlaybackStartRequest
}

sealed interface YnisonPlayerStateUpdateKind {
    data class UpdatePlayingStatus(val status: YnisonPlayingStatus) : YnisonPlayerStateUpdateKind
    data class UpdateOptions(val options: YnisonPlayerOptions) : YnisonPlayerStateUpdateKind
    data class UpdateState(val state: YnisonPlayerState) : YnisonPlayerStateUpdateKind
}

sealed interface YnisonPlayerCommand {
    data object Play : YnisonPlayerCommand
    data object Pause : YnisonPlayerCommand
    data object Next : YnisonPlayerCommand
    data class Prev(val force: Boolean = false) : YnisonPlayerCommand
    data class Seek(val positionMs: Long) : YnisonPlayerCommand
    data class PlayItem(val index: Int) : YnisonPlayerCommand
    data class SetRepeatMode(val repeatMode: YnisonRepeatMode) : YnisonPlayerCommand
    data class SetShuffleMode(val shuffleMode: YnisonShuffleMode) : YnisonPlayerCommand
    data class SetPlaybackSpeed(val speed: Double) : YnisonPlayerCommand
    data class AddTracksToQueue(
        val tracks: List<YnisonTrackRef>,
        val insertIndex: Int? = null,
        val trackSource: YnisonTrackSource,
    ) : YnisonPlayerCommand
    data class MoveInQueue(val sourceIndex: Int, val destinationIndex: Int) : YnisonPlayerCommand
    data class RemoveFromQueue(val indices: List<Int>) : YnisonPlayerCommand
    data class PerformPlaybackRequest(
        val analyticsContext: YnisonAnalyticsContext,
        val request: YnisonPlaybackStartRequest,
    ) : YnisonPlayerCommand
}

sealed interface YnisonV2Request {
    val rid: String

    data class Connect(
        override val rid: String,
        val playerStateSnapshot: YnisonPlayerStateSnapshot,
        val profile: YnisonDeviceProfile,
        val volume: Double,
        val isCurrentlyActive: Boolean,
        val activityInterception: YnisonActivityInterception = YnisonActivityInterception.DO_NOT_INTERCEPT_BY_DEFAULT,
    ) : YnisonV2Request

    data class PlayerStateUpdate(
        override val rid: String,
        val version: YnisonStateVersion,
        val command: YnisonPlayerStateUpdateKind,
    ) : YnisonV2Request

    data class PlayerCommandRequest(
        override val rid: String,
        val expectedRevision: String,
        val command: YnisonPlayerCommand,
    ) : YnisonV2Request

    data class Volume(
        override val rid: String,
        val deviceId: String,
        val volume: Double,
    ) : YnisonV2Request

    data class ActiveDevice(
        override val rid: String,
        val deviceId: String?,
    ) : YnisonV2Request

    data class SessionParams(
        override val rid: String,
        val muteEventsIfPassive: Boolean,
        val connectionType: YnisonConnectionType = YnisonConnectionType.UNSPECIFIED_TYPE,
    ) : YnisonV2Request
}

// ---------- Inbound Events & Errors ----------

data class YnisonServerError(
    val message: String,
    val grpcCode: Int? = null,
    val httpCode: Int? = null,
    val ynisonErrorCode: String? = null,
    val backoffMillis: List<Long> = emptyList(),
    val goAwaySeconds: Long = 0L,
    val contractCode: String? = null,
    val reason: String? = null,
    val commandApplied: Boolean? = null,
    val rid: String = "",
) {
    val isRebalance: Boolean
        get() = ynisonErrorCode == "300100001" || ynisonErrorCode == "300100002"

    val isDeviceDisplaced: Boolean
        get() = ynisonErrorCode == "400090001"

    val isActiveDeviceV1FallbackRequired: Boolean
        get() = grpcCode == 9 &&
            ynisonErrorCode == "400090004" &&
            contractCode == "CONTRACT_V1_FALLBACK_REQUIRED" &&
            reason == "ACTIVE_DEVICE_USES_V1" &&
            commandApplied == false

    val isProtocolUnsupported: Boolean
        get() = grpcCode == 9 && ynisonErrorCode == "400090005"

    val isUnauthorized: Boolean
        get() = grpcCode == 7 || grpcCode == 16 || httpCode == 401 || httpCode == 403
}

sealed interface YnisonV2Event {
    data class FullState(
        val rid: String,
        val fullState: YnisonFullState,
        val isHandover: Boolean = false,
    ) : YnisonV2Event

    data class ForwardedPlayerStateCommand(
        val rid: String,
        val version: YnisonStateVersion,
        val command: YnisonPlayerStateUpdateKind,
    ) : YnisonV2Event

    data class ForwardedPlayerCommand(
        val rid: String,
        val expectedRevision: String,
        val command: YnisonPlayerCommand,
    ) : YnisonV2Event

    data class DeviceStatesUpdate(
        val rid: String,
        val devices: List<YnisonDevice>,
    ) : YnisonV2Event

    data class ServerError(
        val error: YnisonServerError,
    ) : YnisonV2Event
}
