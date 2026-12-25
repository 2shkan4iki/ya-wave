package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class YnisonPlaying(
    val entityType: String = "",
    val entityId: String = "",
    val trackIds: List<String> = emptyList(),
    val index: Int = 0,
    val progressMs: Long = 0L,
    val timestampMs: Long = 0L,
) {
    fun trackId(): String? = trackIds.getOrNull(index)
}

data class YnisonPlayable(
    val id: String,
    val albumId: String = "",
    val title: String = "",
)

data class YnisonNow(
    val entityType: String,
    val entityId: String,
    val from: String,
    val tracks: List<YnisonPlayable>,
    val index: Int,
    val progressMs: Long,
    val durationMs: Long,
    val session: String = "",
)

/**
 * Ynison WebSocket API for reading and publishing playback state.
 */
class YnisonApi(
    private val client: HttpClient = HttpClientFactory.create(),
    private val protectionGuard: ApiProtectionGuard? = null,
) {
    companion object {
        const val REDIRECT_URL = "wss://ynison.music.yandex.ru/redirector.YnisonRedirectService/GetRedirectToYnison"
        const val TIMEOUT_MS = 10_000L
        private const val FAILURE_COOLDOWN_MS = 60_000L
        private val YNISON_HOST_REGEX = Regex("""^[A-Za-z0-9.-]+(:[0-9]{1,5})?$""")

        internal fun isValidYnisonHost(host: String): Boolean {
            val trimmed = host.trim()
            if (trimmed.isEmpty()) return false
            if (!YNISON_HOST_REGEX.matches(trimmed)) return false
            val colonIdx = trimmed.indexOf(':')
            val hostname = (if (colonIdx >= 0) trimmed.substring(0, colonIdx) else trimmed).lowercase()
            if (colonIdx >= 0) {
                val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: return false
                if (port !in 1..65535) return false
            }
            if (hostname.startsWith('.') || hostname.endsWith('.') || hostname.contains("..")) return false
            return hostname == "yandex.ru" || hostname.endsWith(".yandex.ru") ||
                hostname == "yandex.net" || hostname.endsWith(".yandex.net")
        }

        internal fun shadowHello(deviceId: String): JsonObject {
            val version = buildJsonObject {
                put("device_id", deviceId)
                put("version", 0)
                put("timestamp_ms", 0)
            }
            return buildJsonObject {
                put(
                    "update_full_state",
                    buildJsonObject {
                        put(
                            "player_state",
                            buildJsonObject {
                                put(
                                    "player_queue",
                                    buildJsonObject {
                                        put("current_playable_index", -1)
                                        put("entity_id", "")
                                        put("entity_type", "VARIOUS")
                                        put("playable_list", JsonArray(emptyList()))
                                        put("options", buildJsonObject { put("repeat_mode", "NONE") })
                                        put("entity_context", "BASED_ON_ENTITY_BY_DEFAULT")
                                        put("version", version)
                                        put("from_optional", "")
                                    },
                                )
                                put(
                                    "status",
                                    buildJsonObject {
                                        put("duration_ms", 0)
                                        put("paused", true)
                                        put("playback_speed", 1)
                                        put("progress_ms", 0)
                                        put("version", version)
                                    },
                                )
                            },
                        )
                        put(
                            "device",
                            buildJsonObject {
                                put(
                                    "capabilities",
                                    buildJsonObject {
                                        put("can_be_player", false)
                                        put("can_be_remote_controller", false)
                                        put("volume_granularity", 0)
                                    },
                                )
                                put(
                                    "info",
                                    buildJsonObject {
                                        put("device_id", deviceId)
                                        put("type", "WEB")
                                        put("title", "YaWave")
                                        put("app_name", "Chrome")
                                    },
                                )
                                put("volume_info", buildJsonObject { put("volume", 0) })
                                put("is_shadow", true)
                            },
                        )
                        put("is_currently_active", false)
                    },
                )
                put("rid", deviceId)
                put("player_action_timestamp_ms", 0)
                put("activity_interception_type", "DO_NOT_INTERCEPT_BY_DEFAULT")
            }
        }

        internal fun parseState(state: JsonElement): YnisonPlaying? {
            val player = state.asObj()?.get("player_state") ?: return null
            val queue = player.asObj()?.get("player_queue") ?: return null
            val status = player.asObj()?.get("status") ?: return null
            val entries = queue.asObj()?.get("playable_list").asArr() ?: return null
            val selectedLong = queue.asObj()?.get("current_playable_index").asLong() ?: return null
            if (selectedLong < 0L || selectedLong >= entries.size) return null
            val selected = selectedLong.toInt()
            fun isTrack(p: JsonElement): Boolean = p.asObj()?.get("playable_type").asStr() == "TRACK"
            if (!isTrack(entries[selected])) return null
            val index = entries.subList(0, selected).count(::isTrack)
            val trackIds = entries.filter(::isTrack).map { it.asObj()?.get("playable_id").asStr() ?: "" }
            val progressRaw = status.asObj()?.get("progress_ms")
            val progressMs = progressRaw.asLong() ?: progressRaw.asStr()?.toLongOrNull() ?: 0L
            fun versionTs(node: JsonElement): Long {
                val raw = node.asObj()?.get("version")?.asObj()?.get("timestamp_ms")
                return raw.asLong() ?: raw.asStr()?.toLongOrNull() ?: 0L
            }
            val timestampMs = maxOf(versionTs(status), versionTs(queue))
            return YnisonPlaying(
                entityType = queue.asObj()?.get("entity_type").asStr() ?: "",
                entityId = queue.asObj()?.get("entity_id").asStr() ?: "",
                trackIds = trackIds,
                index = index,
                progressMs = progressMs,
                timestampMs = timestampMs,
            )
        }
    }

    private class YnisonCooldownException(message: String) : IllegalStateException(message)

    @Volatile
    private var lastFailureEpochMs: Long = 0L

    private fun ensureAllowed() {
        if (protectionGuard?.isBlocked(RequestClass.Catalog) == true) {
            throw YnisonCooldownException("ynison: приостановлен защитной паузой API")
        }
        val lastFail = lastFailureEpochMs
        if (lastFail > 0L && currentEpochMillis() - lastFail < FAILURE_COOLDOWN_MS) {
            throw YnisonCooldownException("ynison: временная пауза после ошибки соединения")
        }
    }

    /** Fetch remote playback state in shadow mode. */
    suspend fun playing(token: String, deviceId: String): Result<YnisonPlaying> = runCatching {
        ensureAllowed()
        val (ws, state) = connect(token, deviceId)
        try { ws.close() } catch (_: Throwable) {}
        val parsed = parseState(state) ?: error("ynison: пустое состояние")
        lastFailureEpochMs = 0L
        parsed
    }.onFailure { err ->
        if (err is CancellationException) throw err
        if (err !is YnisonCooldownException) {
            lastFailureEpochMs = currentEpochMillis()
        }
    }

    /** Publish current playback state so other clients and future launches resume here. */
    suspend fun publish(token: String, deviceId: String, now: YnisonNow): Result<Unit> = runCatching {
        ensureAllowed()
        val (ws, _) = connect(token, deviceId)
        try {
            val ts = currentEpochMillis()
            val version = buildJsonObject {
                put("device_id", deviceId)
                put("version", ts)
                put("timestamp_ms", ts)
            }
            val radio = now.entityType == "RADIO"
            val list = now.tracks.map { t ->
                buildJsonObject {
                    put("playable_id", t.id)
                    put("album_id_optional", t.albumId)
                    put("playable_type", "TRACK")
                    put("from", now.from)
                    put("title", t.title)
                    if (radio) {
                        put("track_info", buildJsonObject { put("track_source_key", 0) })
                    }
                }
            }
            val queue = buildJsonObject {
                put("current_playable_index", now.index)
                put("entity_id", now.entityId)
                put("entity_type", now.entityType)
                put("playable_list", JsonArray(list))
                put("options", buildJsonObject { put("repeat_mode", "NONE") })
                put("entity_context", "BASED_ON_ENTITY_BY_DEFAULT")
                put("version", version)
                put("from_optional", now.from)
                if (radio && now.session.isNotEmpty()) {
                    val next = if (now.index + 1 < list.size) list.subList(now.index + 1, list.size) else emptyList()
                    put(
                        "adding_options_optional",
                        buildJsonObject {
                            put("radio_options", buildJsonObject { put("session_id", now.session) })
                        },
                    )
                    put(
                        "queue",
                        buildJsonObject {
                            put(
                                "wave_queue",
                                buildJsonObject {
                                    put("recommended_playable_list", JsonArray(next))
                                    put("live_playable_index", now.index)
                                    put(
                                        "entity_options",
                                        buildJsonObject {
                                            put(
                                                "wave_entity_optional",
                                                buildJsonObject {
                                                    put("session_id", now.session)
                                                    put("seeds", JsonArray(emptyList()))
                                                },
                                            )
                                            put(
                                                "track_sources",
                                                buildJsonArray {
                                                    add(
                                                        buildJsonObject {
                                                            put("key", 0)
                                                            put(
                                                                "wave_source",
                                                                buildJsonObject { put("source_type", "ONLINE_BY_DEFAULT") },
                                                            )
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
            }
            val update = buildJsonObject {
                put(
                    "update_player_state",
                    buildJsonObject {
                        put(
                            "player_state",
                            buildJsonObject {
                                put("player_queue", queue)
                                put(
                                    "status",
                                    buildJsonObject {
                                        put("duration_ms", now.durationMs)
                                        put("paused", true)
                                        put("playback_speed", 1)
                                        put("progress_ms", now.progressMs)
                                        put("version", version)
                                    },
                                )
                            },
                        )
                    },
                )
                put("rid", "$deviceId-$ts")
                put("player_action_timestamp_ms", ts)
                put("activity_interception_type", "DO_NOT_INTERCEPT_BY_DEFAULT")
            }
            withTimeout(TIMEOUT_MS) {
                ws.send(Frame.Text(HttpClientFactory.json.encodeToString(JsonElement.serializer(), update)))
            }
            val reply = readJson(ws)
            reply.asObj()?.get("error")?.let { e -> error("ynison отклонил состояние: $e") }
            lastFailureEpochMs = 0L
        } finally {
            try { ws.close() } catch (_: Throwable) {}
        }
    }.onFailure { err ->
        if (err is CancellationException) throw err
        if (err !is YnisonCooldownException) {
            lastFailureEpochMs = currentEpochMillis()
        }
    }

    private suspend fun connect(token: String, deviceId: String): Pair<DefaultWebSocketSession, JsonElement> {
        val info = HttpClientFactory.json.encodeToString(
            JsonElement.serializer(),
            buildJsonObject {
                put("app_name", "Chrome")
                put("type", 1)
            },
        )
        val initialProtocol = buildJsonObject {
            put("Ynison-Device-Id", deviceId)
            put("Ynison-Device-Info", info)
        }
        val redirectWs = open(REDIRECT_URL, token, initialProtocol)
        val to = try {
            readJson(redirectWs)
        } finally {
            try { redirectWs.close() } catch (_: Throwable) {}
        }
        val host = (to.asObj()?.get("host").asStr() ?: error("ynison: нет host")).trim()
        require(isValidYnisonHost(host)) { "ynison: недопустимый host" }
        val fullProtocol = buildJsonObject {
            put("Ynison-Device-Id", deviceId)
            put("Ynison-Device-Info", info)
            to.asObj()?.get("redirect_ticket")?.let { put("Ynison-Redirect-Ticket", it) }
            to.asObj()?.get("session_id")?.let { put("Ynison-Session-Id", it) }
        }
        val ws = open("wss://$host/ynison_state.YnisonStateService/PutYnisonState", token, fullProtocol)
        try {
            withTimeout(TIMEOUT_MS) {
                ws.send(Frame.Text(HttpClientFactory.json.encodeToString(JsonElement.serializer(), shadowHello(deviceId))))
            }
            val state = readJson(ws)
            return ws to state
        } catch (e: Throwable) {
            try { ws.close() } catch (_: Throwable) {}
            throw e
        }
    }

    private suspend fun open(url: String, token: String, protocol: JsonObject): DefaultWebSocketSession {
        val protoStr = HttpClientFactory.json.encodeToString(JsonElement.serializer(), protocol)
        val cleanToken = token.trim().removePrefix("OAuth ").trim()
        return withTimeout(TIMEOUT_MS) {
            client.webSocketSession(url) {
                header(HttpHeaders.SecWebSocketProtocol, "Bearer, v2, $protoStr")
                header(HttpHeaders.Origin, "https://music.yandex.ru")
                header(HttpHeaders.Authorization, "OAuth $cleanToken")
            }
        }
    }

    private suspend fun readJson(ws: DefaultWebSocketSession): JsonElement = withTimeout(TIMEOUT_MS) {
        for (frame in ws.incoming) {
            when (frame) {
                is Frame.Text -> return@withTimeout HttpClientFactory.json.parseToJsonElement(frame.readText())
                is Frame.Close -> error("ynison закрыл соединение")
                else -> Unit
            }
        }
        error("ynison закрыл соединение")
    }
}
