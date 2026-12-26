package com.yawave.app.network.reporting

import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.RequestClass
import com.yawave.app.network.YaMusicApi
import io.ktor.client.request.parameter
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Wire payload for a Yandex Music `/plays` event matching `MarshalX/yandex-music-api` `Play`. */
data class PlayEventPayload(
    val from: String = "yawave",
    val playId: String,
    val trackId: String,
    val albumId: String? = null,
    val playlistId: String? = null,
    val timestampIso: String,
    val startTimestampIso: String,
    val totalPlayedSeconds: Double,
    val startPositionSeconds: Double,
    val endPositionSeconds: Double,
    val trackLengthSeconds: Double,
    val changeReason: String? = null,
    val context: String = "various",
    val contextItem: String? = null,
    val radioSessionId: String? = null,
    val batchId: String? = null,
    val navigationId: String? = null,
    val playbackActionId: String? = null,
    val fromCache: Boolean = false,
    val seek: Boolean = false,
    val pause: Boolean = false,
    val isRepeated: Boolean = false,
    val isLivePlayableIndex: Boolean = false,
)

/** Serialize this play event to camelCase wire JSON, omitting null optional fields. */
fun PlayEventPayload.toWireJson(): JsonObject = buildJsonObject {
    put("from", from)
    put("playId", playId)
    put("trackId", trackId)
    albumId?.takeIf { it.isNotEmpty() }?.let { put("albumId", it) }
    if (context == "playlist" && contextItem?.contains(':') == true) {
        playlistId?.takeIf { it.isNotEmpty() }?.let { put("playlistId", it) }
    }
    put("timestamp", timestampIso)
    put("startTimestamp", startTimestampIso)
    put("totalPlayedSeconds", roundSeconds3(totalPlayedSeconds))
    put("startPositionSeconds", roundSeconds3(startPositionSeconds))
    put("endPositionSeconds", roundSeconds3(endPositionSeconds))
    put("trackLengthSeconds", roundSeconds3(trackLengthSeconds))
    changeReason?.let { put("changeReason", it) }
    put("context", context)
    contextItem?.takeIf { it.isNotEmpty() }?.let { put("contextItem", it) }
    radioSessionId?.takeIf { it.isNotEmpty() }?.let { put("radioSessionId", it) }
    batchId?.takeIf { it.isNotEmpty() }?.let { put("batchId", it) }
    navigationId?.takeIf { it.isNotEmpty() }?.let { put("navigationId", it) }
    playbackActionId?.takeIf { it.isNotEmpty() }?.let { put("playbackActionId", it) }
    put("fromCache", fromCache)
    put("seek", seek)
    put("pause", pause)
    put("isRepeated", isRepeated)
    put("isLivePlayableIndex", isLivePlayableIndex)
}

private fun roundSeconds3(value: Double): Double {
    if (!value.isFinite()) return 0.0
    return (value * 1_000.0).roundToLong() / 1_000.0
}

/**
 * Report one or more play events to `POST /plays?clientNow=...`.
 * Uses [RequestClass.BackgroundAuto] so protection cooldowns pause background reporting cleanly.
 */
suspend fun YaMusicApi.reportPlays(
    plays: List<PlayEventPayload>,
    clientNowIso: String = ApiCrypto.isoNow(),
): Result<Unit> = runCatching {
    if (plays.isEmpty()) return@runCatching
    val body = buildJsonObject {
        put(
            "plays",
            buildJsonArray {
                for (play in plays) {
                    add(play.toWireJson())
                }
            },
        )
    }
    sendRaw(
        method = HttpMethod.Post,
        pathOrUrl = "/plays",
        desktop = true,
        query = listOf("clientNow" to clientNowIso),
        jsonBody = body,
        requestClass = RequestClass.BackgroundAuto,
    )
}

/**
 * Save current playback position for a podcast episode or audiobook to
 * `POST /streams/progress/save-current` using query parameters and no body.
 */
suspend fun YaMusicApi.saveStreamProgress(
    trackId: String,
    positionSec: Long,
    trackLengthSec: Long,
    finished: Boolean,
    timestampIso: String = ApiCrypto.isoNow(),
): Result<Unit> = runCatching {
    val safePositionSec = positionSec.coerceAtLeast(0L)
    val safeLengthSec = trackLengthSec.coerceAtLeast(0L)
    val (status, text) = executeText(
        httpMethod = HttpMethod.Post,
        pathOrUrl = "/streams/progress/save-current",
        desktop = true,
        requestClass = RequestClass.BackgroundAuto,
    ) {
        parameter("trackId", trackId)
        parameter("positionSec", safePositionSec)
        parameter("trackLengthSec", safeLengthSec)
        parameter("finished", finished.toString())
        parameter("timestamp", timestampIso)
    }
    if (!status.isSuccess()) {
        error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}")
    }
}

/** Transport abstraction for [PlayReporter] to enable unit testing without HTTP. */
interface PlayReportingTransport {
    suspend fun reportPlays(
        plays: List<PlayEventPayload>,
        clientNowIso: String,
    ): Result<Unit>

    suspend fun saveStreamProgress(
        trackId: String,
        positionSec: Long,
        trackLengthSec: Long,
        finished: Boolean,
        timestampIso: String,
    ): Result<Unit>
}

/** Default [PlayReportingTransport] backed by [YaMusicApi]. */
class YaMusicPlayReportingTransport(
    private val api: YaMusicApi,
) : PlayReportingTransport {
    override suspend fun reportPlays(
        plays: List<PlayEventPayload>,
        clientNowIso: String,
    ): Result<Unit> = api.reportPlays(plays, clientNowIso)

    override suspend fun saveStreamProgress(
        trackId: String,
        positionSec: Long,
        trackLengthSec: Long,
        finished: Boolean,
        timestampIso: String,
    ): Result<Unit> = api.saveStreamProgress(
        trackId = trackId,
        positionSec = positionSec,
        trackLengthSec = trackLengthSec,
        finished = finished,
        timestampIso = timestampIso,
    )
}
