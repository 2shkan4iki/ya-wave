package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.hexColor
import com.yawave.app.network.JsonParsers.parseBatch
import com.yawave.app.network.JsonParsers.parseLikedWaves
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.radioList
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.JsonParsers.strOf
import com.yawave.app.network.JsonParsers.waveKey
import com.yawave.app.network.model.Batch
import com.yawave.app.network.model.RadioStation
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WAVE_SHADOWBAN_ERR
import com.yawave.app.network.model.WaveSession
import com.yawave.app.network.model.WaveSettingGroup
import com.yawave.app.network.model.WaveSettingOption
import com.yawave.app.network.model.WheelItem
import com.yawave.app.network.model.pic
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Rotor endpoints for My Vibe, wave settings, vibe wheel, and playback feedback.
 */
object WaveHelpers {
    fun isActivity(seed: String): Boolean = seed.startsWith("activity:")

    fun stationLikable(station: String): Boolean =
        station != WAVE && station != "diversity:reshuffle" && !station.startsWith("playlist:")

    fun stationSharable(station: String): Boolean {
        if (!stationLikable(station)) return false
        val prefix = station.substringBefore(':')
        return prefix != "multivibe" && prefix != "user"
    }

    /** Rotor session feedback payload: `radioStarted`, `trackStarted`, `trackFinished`, or `skip`. */
    fun sessionEvent(
        kind: String,
        track: String? = null,
        played: Double? = null,
        length: Double? = null,
        batchId: String = "",
        from: String = "",
    ): JsonObject = buildJsonObject {
        put(
            "event",
            buildJsonObject {
                put("type", kind)
                put("timestamp", ApiCrypto.isoNow())
                if (kind == "radioStarted") put("from", from)
                if (track != null) put("trackId", track)
                if (played != null) put("totalPlayedSeconds", played)
                if (length != null) put("trackLengthSeconds", length)
            },
        )
        put("from", from)
        if (batchId.isNotEmpty() && kind != "radioStarted") {
            put("batchId", batchId)
        }
    }
}

private suspend fun YaMusicApi.sessionReq(path: String, body: JsonElement): JsonElement {
    val headers = if (lessAi) listOf("X-Yandex-Music-AI-Content-Rate" to "reduced") else emptyList()
    return sendRaw(
        HttpMethod.Post,
        path,
        desktop = true,
        jsonBody = body,
        extraHeaders = headers,
        requestClass = RequestClass.Wave,
    )
}

private fun YaMusicApi.parseBatchChecked(v: JsonElement, session: String): Batch = try {
    parseBatch(v, session)
} catch (err: Throwable) {
    if (err.message == WAVE_SHADOWBAN_ERR) {
        throw protectionGuard.recordWaveShadowban(WAVE_SHADOWBAN_ERR)
    }
    throw err
}

/** Fetch wave tracks via a rotor session. */
suspend fun YaMusicApi.waveSession(
    station: String = WAVE,
    session: WaveSession = WaveSession.New,
    queue: List<String> = emptyList(),
    feedbacks: List<JsonElement> = emptyList(),
): Result<Batch> = runSuspendCatching {
    when (session) {
        is WaveSession.Next -> {
            val body = buildJsonObject {
                put("queue", JsonArray(queue.map(::JsonPrimitive)))
                if (feedbacks.isNotEmpty()) put("feedbacks", JsonArray(feedbacks))
            }
            val res = runSuspendCatching {
                parseBatchChecked(sessionReq("/rotor/session/${session.id}/tracks", body), session.id)
            }
            if (res.isSuccess) return@runSuspendCatching res.getOrThrow()
            val err = res.exceptionOrNull()
            if (err is CancellationException || err is ApiProtectionException) throw err
        }
        is WaveSession.Clone -> {
            val body = buildJsonObject {
                put("queue", JsonArray(queue.map(::JsonPrimitive)))
                put("includeTracksInResponse", true)
                put("includeWaveModel", true)
                put("interactive", false)
                if (!allowExplicit) put("allowExplicit", false)
            }
            val res = runSuspendCatching {
                val v = sessionReq("/rotor/session/${session.id}/clone", body)
                parseBatchChecked(v, strOf(v, "radioSessionId"))
            }
            if (res.isSuccess) return@runSuspendCatching res.getOrThrow()
            val err = res.exceptionOrNull()
            if (err is CancellationException || err is ApiProtectionException) throw err
        }
        WaveSession.New, is WaveSession.Tuned -> Unit
    }

    val seeds = station.split(',').toMutableList()
    if (station == WAVE) {
        when (session) {
            is WaveSession.Tuned -> seeds.addAll(session.settings.filter { it.isNotEmpty() })
            else -> seeds.addAll(waveSettings())
        }
    }
    val body = buildJsonObject {
        put("seeds", JsonArray(seeds.map(::JsonPrimitive)))
        put("includeTracksInResponse", true)
        put("includeWaveModel", true)
        put("interactive", true)
        if (!allowExplicit) put("allowExplicit", false)
    }
    val v = sessionReq("/rotor/session/new", body)
    parseBatchChecked(v, strOf(v, "radioSessionId"))
}

/** Fetch the server program used to rank cached tracks for offline My Vibe. */
suspend fun YaMusicApi.offlineRecommenderSource(
    autoCachedLikedTracks: List<String>,
    autoCachedRecommenderTracks: List<String>,
    userCachedTracks: List<String>,
): Result<List<Int>> = runSuspendCatching {
    val body = buildJsonObject {
        put("autoCachedLikedTracks", JsonArray(autoCachedLikedTracks.map(::JsonPrimitive)))
        put("autoCachedRecommenderTracks", JsonArray(autoCachedRecommenderTracks.map(::JsonPrimitive)))
        put("userCachedTracks", JsonArray(userCachedTracks.map(::JsonPrimitive)))
    }
    val result = sendRaw(
        HttpMethod.Post,
        "/rotor/get-offline-recommender",
        desktop = true,
        jsonBody = body,
        requestClass = RequestClass.BackgroundAuto,
    )
    JsonParsers.parseOfflineRecommenderWords(result.asObj()?.get("offlineRecommenderSource"))
        ?.takeIf { it.isNotEmpty() }
        ?: error("offlineRecommenderSource должен содержать непустой массив Int32 размером не более 1048576 слов")
}

/** Report track play event to `/plays`. */
suspend fun YaMusicApi.plays(uid: String, play: JsonElement): Result<Unit> = runSuspendCatching {
    if (protectionGuard.isBlocked(RequestClass.Wave)) return@runSuspendCatching
    val now = ApiCrypto.isoNow()
    val payload = buildJsonObject { put("plays", buildJsonArray { add(play) }) }
    val (status, text) = executeText(HttpMethod.Post, "/plays", desktop = true, requestClass = RequestClass.Wave) {
        header("X-Yandex-Music-Multi-Auth-User-Id", uid)
        parameter("clientNow", now)
        contentType(ContentType.Application.Json)
        setBody(HttpClientFactory.json.encodeToString(JsonElement.serializer(), payload))
    }
    if (!status.isSuccess()) error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}")
}

/** Sync playback progress for a podcast episode or audiobook. */
suspend fun YaMusicApi.progressSync(trackId: String, positionSec: Long, lengthSec: Long): Result<Unit> = runSuspendCatching {
    if (protectionGuard.isBlocked(RequestClass.Catalog)) return@runSuspendCatching
    val now = ApiCrypto.isoNow()
    val payload = buildJsonObject {
        put("lastSyncTimestamp", now)
        put(
            "trackStreams",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("trackId", trackId)
                        put("positionSec", positionSec)
                        put("trackLengthSec", lengthSec)
                        put("finished", positionSec >= lengthSec)
                        put("timestamp", now)
                    },
                )
            },
        )
    }
    val (status, text) = executeText(
        HttpMethod.Post,
        "/streams/progress/sync",
        desktop = true,
        requestClass = RequestClass.Catalog,
    ) {
        contentType(ContentType.Application.Json)
        setBody(HttpClientFactory.json.encodeToString(JsonElement.serializer(), payload))
    }
    if (!status.isSuccess()) error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}")
}

/** Last selected My Vibe settings across clients. */
suspend fun YaMusicApi.waveSettings(): List<String> {
    val v = runSuspendCatching { get("/rotor/wave/last") }.getOrNull() ?: return emptyList()
    val seeds = v.asObj()?.get("seeds").asArr().orEmpty().mapNotNull { it.asStr() }
    val (settings, rest) = seeds.partition { it.startsWith("setting") }
    return if (rest == listOf(WAVE)) settings else emptyList()
}

/** Header and title of the last played wave if it matches `station`. */
suspend fun YaMusicApi.waveTitle(station: String): Pair<String, String>? {
    val v = runSuspendCatching { get("/rotor/wave/last") }.getOrNull() ?: return null
    val name = strOf(v, "name")
    return if (v.pointer("/seeds/0").asStr() == station && name.isNotEmpty()) {
        strOf(v, "description") to name
    } else {
        null
    }
}

/** Recommended radio stations from the dashboard. */
suspend fun YaMusicApi.radioDashboard(): Result<List<RadioStation>> = runSuspendCatching {
    val v = get("/rotor/stations/dashboard", listOf("language" to lang))
    v.asObj()?.get("stations")?.let(::radioList) ?: emptyList()
}

/** Full catalog of radio stations by genre, activity, mood, and era. */
suspend fun YaMusicApi.radioStations(): Result<List<RadioStation>> = runSuspendCatching {
    radioList(get("/rotor/stations/list", listOf("language" to lang)))
}

/** Available My Vibe setting groups from the server. */
suspend fun YaMusicApi.waveSettingGroups(): Result<List<WaveSettingGroup>> = runSuspendCatching {
    val v = get("/rotor/wave/settings", listOf("language" to lang))
    val all = v.asObj()?.get("settingRestrictions")?.asObj() ?: error("нет settingRestrictions")
    val activities = v.asObj()?.get("blocks").asArr().orEmpty()
        .filter { it.asObj()?.get("type").asStr() == "contexts" }
        .flatMap { it.asObj()?.get("items").asArr().orEmpty() }
        .mapNotNull { it ->
            val type = it.pointer("/id/type").asStr() ?: return@mapNotNull null
            val tag = it.pointer("/id/tag").asStr() ?: return@mapNotNull null
            WaveSettingOption(
                name = strOf(it, "name"),
                seed = "$type:$tag",
                image = it.asObj()?.get("fullImageUrl").asStr()?.let { u -> pic(u, 200) },
                any = false,
            )
        }
    val groups = mutableListOf<WaveSettingGroup>()
    if (activities.isNotEmpty()) {
        val activityGroupTitle = if (lang.equals("en", ignoreCase = true)) "Activity" else "Под занятие"
        groups.add(WaveSettingGroup(name = activityGroupTitle, options = activities))
    }
    for (key in listOf("diversity", "moodEnergy", "language")) {
        val g = all[key] ?: continue
        val opts = g.asObj()?.get("possibleValues").asArr().orEmpty().map { o ->
            WaveSettingOption(
                name = strOf(o, "name"),
                seed = strOf(o, "serializedSeed"),
                image = o.asObj()?.get("imageUrl").asStr(),
                any = o.asObj()?.get("unspecified").asBool() ?: false,
            )
        }
        groups.add(WaveSettingGroup(name = strOf(g, "name"), options = opts))
    }
    groups
}

/** Send rotor session feedback. */
suspend fun YaMusicApi.sessionFeedback(session: String, body: JsonElement): Result<Unit> = runSuspendCatching {
    if (protectionGuard.isBlocked(RequestClass.Wave)) return@runSuspendCatching
    sessionReq("/rotor/session/$session/feedback/", body).let {}
}

/** Send rotor station feedback. */
suspend fun YaMusicApi.feedback(
    station: String,
    kind: String,
    track: String? = null,
    played: Double? = null,
    batchId: String = "",
    from: String = "",
): Result<Unit> = runSuspendCatching {
    if (protectionGuard.isBlocked(RequestClass.Wave)) return@runSuspendCatching
    val body = buildJsonObject {
        put("type", kind)
        put("timestamp", currentEpochMillis().toDouble() / 1_000.0)
        if (kind == "radioStarted") put("from", from)
        if (track != null) put("trackId", track)
        if (played != null) put("totalPlayedSeconds", played)
    }
    val query = if (batchId.isNotEmpty()) listOf("batch-id" to batchId) else emptyList()
    send(
        HttpMethod.Post,
        "/rotor/station/$station/feedback",
        query = query,
        jsonBody = body,
        requestClass = RequestClass.Wave,
    ).let {}
}

/** Fetch the vibe wheel for the active wave. */
suspend fun YaMusicApi.wheel(seeds: List<String> = emptyList()): Result<List<WheelItem>> = runSuspendCatching {
    val body = if (seeds.isEmpty()) {
        buildJsonObject {}
    } else {
        buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put("type", "WAVE")
                    put("data", buildJsonObject { put("seeds", JsonArray(seeds.map(::JsonPrimitive))) })
                },
            )
        }
    }
    val v = postRaw("/wheel/new", body)
    v.asObj()?.get("items").asArr().orEmpty().mapNotNull { it ->
        val d = it.asObj()?.get("data") ?: return@mapNotNull null
        val name = d.pointer("/wave/name").asStr() ?: return@mapNotNull null
        val entityType = d.pointer("/agent/entity/type").asStr()
        WheelItem(
            name = name,
            description = strOf(it, "description"),
            cover = d.pointer("/agent/cover/uri").asStr(),
            round = entityType == "artist",
            controlAccent = it.asObj()?.get("style").asStr() == "CONTROL_ACCENT",
            entityType = entityType,
            color = hexColor(d.pointer("/agent/cover/color")),
            seeds = d.pointer("/wave/seeds").asArr().orEmpty().mapNotNull { x -> x.asStr() },
        )
    }
}

/** Liked wave keys in the user collection. */
suspend fun YaMusicApi.likedWaves(): Result<Set<String>> = runSuspendCatching {
    val v = postRaw(
        "/collection/sync",
        buildJsonObject {
            put("likedWaves", buildJsonObject { put("allValuesRequired", true) })
        },
    )
    parseLikedWaves(v) ?: error("в ответе нет likedWaves")
}

/** Like or unlike a wave. */
suspend fun YaMusicApi.likeWave(seeds: List<String>, like: Boolean): Result<Unit> = runSuspendCatching {
    val path = if (like) "/collection/v1/waves/like" else "/collection/v1/waves/unlike"
    val normalized = waveKey(seeds).split(',').filter { it.isNotEmpty() }
    postRaw(
        path,
        buildJsonObject {
            put(
                "waves",
                buildJsonArray {
                    add(buildJsonObject { put("seeds", JsonArray(normalized.map(::JsonPrimitive))) })
                },
            )
        },
    ).let {}
}

/** Generate a shareable My Vibe link. */
suspend fun YaMusicApi.shareWave(seeds: List<String>): Result<String> = runSuspendCatching {
    val v = sendRaw(
        HttpMethod.Put,
        "/wave/v1/shares",
        desktop = true,
        jsonBody = buildJsonObject { put("seeds", JsonArray(seeds.map(::JsonPrimitive))) },
    )
    val id = s(v.asObj()?.get("shareId")) ?: error("в ответе нет shareId")
    "https://music.yandex.ru/myvibe/$id"
}
