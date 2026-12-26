package com.yawave.app.network.ynison

import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.HttpClientFactory
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class QueueWindowResult(
    val playableList: List<YnisonTrackPlayable>,
    val currentPlayableIndex: Int,
    val livePlayableIndex: Int,
    val shuffleIndices: List<Int>?,
    val windowToFullIndices: List<Int>,
)

object YnisonV2Codec {
    const val TARGET_API_VERSION = "0.0.1"
    const val WINDOW_SIZE = 150
    const val WINDOW_LIMIT = 200

    private val json = HttpClientFactory.json

    // ---------- Identity & Helpers ----------

    fun deriveYnisonDeviceId(rawInstallDeviceId: String): String =
        ApiCrypto.sha256Hex("yawave-ynison:$rawInstallDeviceId").take(16)

    fun generateUuidV4(random: Random = Random.Default): String {
        val bytes = random.nextBytes(16)
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        val hex = "0123456789abcdef"
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            val v = bytes[i].toInt() and 0xff
            sb.append(hex[v ushr 4])
            sb.append(hex[v and 0x0f])
        }
        return sb.toString()
    }

    fun encodeHandshakeProtocol(
        profile: YnisonDeviceProfile,
        redirect: YnisonRedirectResponse? = null,
    ): String {
        val deviceInfoJson = encodeJson(
            buildJsonObject {
                put("app_name", profile.appName)
                put("app_version", profile.appVersion)
                put("type", profile.type.wireCode.toString())
            },
        )
        val outerJson = encodeJson(
            buildJsonObject {
                put("Ynison-Device-Id", profile.deviceId)
                put("Ynison-Device-Info", deviceInfoJson)
                if (redirect != null) {
                    put("Ynison-Redirect-Ticket", redirect.redirectTicket)
                    put("Ynison-Session-Id", redirect.sessionId.toString())
                }
            },
        )
        return "Bearer, v2, ${percentEncode(outerJson)}"
    }

    fun sanitizeSpeed(speed: Double): Double =
        if (!speed.isFinite() || speed <= 0.0) 1.0 else speed.coerceIn(0.25, 4.0)

    fun limitStatus(
        status: YnisonPlayingStatus,
        isInfiniteOrLocal: Boolean = false,
    ): YnisonPlayingStatus {
        val speed = sanitizeSpeed(status.playbackSpeed)
        return if (isInfiniteOrLocal || status.durationMs <= 0L) {
            status.copy(progressMs = 0L, durationMs = 0L, playbackSpeed = speed)
        } else {
            status.copy(
                progressMs = status.progressMs.coerceIn(0L, status.durationMs),
                playbackSpeed = speed,
            )
        }
    }

    fun rewindConnectStatus(
        status: YnisonPlayingStatus,
        actionTimestampMs: Long,
        nowMs: Long,
    ): YnisonPlayingStatus {
        val speed = sanitizeSpeed(status.playbackSpeed)
        return if (!status.paused && actionTimestampMs > 0L && nowMs > actionTimestampMs) {
            val elapsedMs = nowMs - actionTimestampMs
            val rewound = (status.progressMs - (elapsedMs * speed).toLong()).coerceAtLeast(0L)
            status.copy(progressMs = rewound, playbackSpeed = speed)
        } else {
            status.copy(playbackSpeed = speed)
        }
    }

    fun buildQueueWindow(
        fullPlayableList: List<YnisonTrackPlayable>,
        currentIndex: Int,
        liveIndex: Int? = null,
        shuffleIndices: List<Int>? = null,
        hasWaveEntity: Boolean = false,
        windowSize: Int = WINDOW_SIZE,
        windowLimit: Int = WINDOW_LIMIT,
    ): QueueWindowResult {
        if (fullPlayableList.isEmpty()) {
            return QueueWindowResult(
                playableList = emptyList(),
                currentPlayableIndex = -1,
                livePlayableIndex = 0,
                shuffleIndices = null,
                windowToFullIndices = emptyList(),
            )
        }

        val safeCurrent = currentIndex.coerceIn(0, fullPlayableList.lastIndex)
        val start: Int
        val endExclusive: Int
        if (fullPlayableList.size <= windowLimit) {
            start = 0
            endExclusive = fullPlayableList.size
        } else {
            val effectiveSize = windowSize.coerceIn(1, minOf(windowLimit, fullPlayableList.size))
            val half = effectiveSize / 2
            start = (safeCurrent - half).coerceIn(0, fullPlayableList.size - effectiveSize)
            endExclusive = start + effectiveSize
        }

        val windowToFull = (start until endExclusive).toList()
        val sliced = fullPlayableList.subList(start, endExclusive).toList()
        val remappedCurrent = safeCurrent - start
        val remappedLive = if (hasWaveEntity) {
            val rawLive = (liveIndex ?: safeCurrent) - start
            rawLive.coerceIn(remappedCurrent, sliced.lastIndex)
        } else {
            sliced.size
        }

        val remappedShuffle = if (shuffleIndices == null) {
            null
        } else {
            val seen = BooleanArray(sliced.size)
            val result = ArrayList<Int>(sliced.size)
            for (fullIdx in shuffleIndices) {
                if (fullIdx in start until endExclusive) {
                    val localIdx = fullIdx - start
                    if (!seen[localIdx]) {
                        seen[localIdx] = true
                        result.add(localIdx)
                    }
                }
            }
            for (localIdx in 0 until sliced.size) {
                if (!seen[localIdx]) {
                    result.add(localIdx)
                }
            }
            result
        }

        return QueueWindowResult(
            playableList = sliced,
            currentPlayableIndex = remappedCurrent,
            livePlayableIndex = remappedLive,
            shuffleIndices = remappedShuffle,
            windowToFullIndices = windowToFull,
        )
    }

    // ---------- Outbound Encoding ----------

    fun encodeRequest(request: YnisonV2Request): String {
        val interception = when (request) {
            is YnisonV2Request.Connect -> request.activityInterception
            else -> YnisonActivityInterception.DO_NOT_INTERCEPT_BY_DEFAULT
        }
        val root = buildJsonObject {
            put("rid", request.rid)
            put("target_api_version", buildJsonObject { put("version", TARGET_API_VERSION) })
            put("activity_interception_type", interception.wireName)
            when (request) {
                is YnisonV2Request.Connect -> {
                    put("connect_command", encodeConnect(request))
                }
                is YnisonV2Request.PlayerStateUpdate -> {
                    put("player_state_command", encodePlayerStateUpdate(request.version, request.command))
                }
                is YnisonV2Request.PlayerCommandRequest -> {
                    put("player_command", encodePlayerCommandRequest(request.expectedRevision, request.command))
                }
                is YnisonV2Request.Volume -> {
                    put(
                        "volume_command",
                        buildJsonObject {
                            put("device_id", request.deviceId)
                            put(
                                "volume_info",
                                buildJsonObject {
                                    put("volume", request.volume.coerceIn(0.0, 1.0))
                                },
                            )
                        },
                    )
                }
                is YnisonV2Request.ActiveDevice -> {
                    put(
                        "active_device_command",
                        buildJsonObject {
                            val id = request.deviceId
                            if (!id.isNullOrEmpty()) {
                                put("device_id", id)
                            }
                        },
                    )
                }
                is YnisonV2Request.SessionParams -> {
                    put(
                        "session_params_command",
                        buildJsonObject {
                            put("mute_events_if_passive", request.muteEventsIfPassive)
                            put("connection_type", request.connectionType.wireName)
                        },
                    )
                }
            }
        }
        return encodeJson(root)
    }

    private fun encodeConnect(req: YnisonV2Request.Connect): JsonObject = buildJsonObject {
        put("player_state_snapshot", encodePlayerStateSnapshot(req.playerStateSnapshot))
        put(
            "device_snapshot",
            buildJsonObject {
                put(
                    "info",
                    buildJsonObject {
                        put("device_id", req.profile.deviceId)
                        put("title", req.profile.title)
                        put("type", req.profile.type.wireName)
                        put("app_name", req.profile.appName)
                        put("app_version", req.profile.appVersion)
                    },
                )
                put(
                    "capabilities",
                    buildJsonObject {
                        put("can_be_player", req.profile.canBePlayer)
                        put("can_be_remote_controller", req.profile.canBeRemoteController)
                        put("can_be_volume_controlled", req.profile.canBeVolumeControlled)
                    },
                )
                put(
                    "volume_info",
                    buildJsonObject {
                        put("volume", req.volume.coerceIn(0.0, 1.0))
                    },
                )
                put("connection_type", req.profile.connectionType.wireName)
                put("is_currently_active", req.isCurrentlyActive)
            },
        )
    }

    private fun encodePlayerStateSnapshot(snapshot: YnisonPlayerStateSnapshot): JsonObject = buildJsonObject {
        put("state", encodePlayerState(snapshot.state))
        put("version", encodeVersion(snapshot.version))
    }

    private fun encodeVersion(version: YnisonStateVersion): JsonObject = buildJsonObject {
        put("revision", version.revision)
        put("action_timestamp_ms", version.actionTimestampMs.toString())
    }

    private fun encodePlayingStatus(status: YnisonPlayingStatus): JsonObject {
        val clamped = limitStatus(status)
        return buildJsonObject {
            put("progress_ms", clamped.progressMs.toString())
            put("duration_ms", clamped.durationMs.toString())
            put("paused", clamped.paused)
            put("playback_speed", clamped.playbackSpeed)
        }
    }

    private fun encodePlayerOptions(options: YnisonPlayerOptions): JsonObject = buildJsonObject {
        put("repeat_mode", options.repeatMode.wireName)
        options.shuffleIndices?.let { indices ->
            put(
                "shuffle",
                buildJsonObject {
                    put(
                        "playable_indices",
                        buildJsonArray {
                            for (idx in indices) add(JsonPrimitive(idx))
                        },
                    )
                },
            )
        }
    }

    private fun encodeFallbackMeta(meta: YnisonFallbackMeta): JsonObject = buildJsonObject {
        put("title", meta.title)
        meta.coverUrl?.let { put("cover_url", it) }
    }

    private fun encodeAnalyticsContext(ctx: YnisonAnalyticsContext): JsonObject = buildJsonObject {
        put("from", ctx.from)
        ctx.navigationId?.let { put("navigation_id", it) }
        ctx.playbackActionId?.let { put("playback_action_id", it) }
    }

    private fun encodeTrackRef(track: YnisonTrackRef): JsonObject = buildJsonObject {
        put("id", track.id)
        track.albumId?.let { put("album_id", it) }
    }

    private fun encodeTrackPlayable(playable: YnisonTrackPlayable): JsonObject = buildJsonObject {
        put("track", encodeTrackRef(playable.track))
        playable.batchId?.let { put("batch_id", it) }
        put("track_source_key", playable.trackSourceKey)
    }

    private fun encodeTrackSource(source: YnisonTrackSource): JsonObject = buildJsonObject {
        when (source) {
            is YnisonTrackSource.WaveSource -> {
                put("analytics_context", encodeAnalyticsContext(source.analyticsContext))
                put(
                    "wave_source",
                    buildJsonObject {
                        put("source_type", source.sourceType.wireName)
                        put("seeds", buildJsonArray { source.seeds.forEach { add(JsonPrimitive(it)) } })
                    },
                )
            }
            is YnisonTrackSource.PhonotekaSource -> {
                put("analytics_context", encodeAnalyticsContext(source.analyticsContext))
                put(
                    "phonoteka_source",
                    buildJsonObject {
                        put("entity_context", source.entityContext.wireName)
                        when (val entity = source.entity) {
                            is YnisonPhonotekaEntity.Artist -> {
                                put("artist", buildJsonObject { put("id", entity.id) })
                            }
                            is YnisonPhonotekaEntity.Playlist -> {
                                put(
                                    "playlist",
                                    buildJsonObject {
                                        put("id", entity.id)
                                        entity.filter?.let { put("filter", it) }
                                    },
                                )
                            }
                            is YnisonPhonotekaEntity.Album -> {
                                put(
                                    "album",
                                    buildJsonObject {
                                        put("id", entity.id)
                                        put("type", entity.type.wireName)
                                    },
                                )
                            }
                            is YnisonPhonotekaEntity.SourceTrack -> {
                                put(
                                    "source_track",
                                    buildJsonObject {
                                        put("id", entity.id)
                                        put("title", entity.title)
                                    },
                                )
                            }
                        }
                    },
                )
            }
        }
    }

    private fun encodeWaveEntity(wave: YnisonWaveEntity): JsonObject = buildJsonObject {
        put("session_id", wave.sessionId)
        put("seeds", buildJsonArray { wave.seeds.forEach { add(JsonPrimitive(it)) } })
        wave.nextRecommendedPlayable?.let { put("next_recommended_playable", encodeTrackPlayable(it)) }
    }

    private fun encodeQueue(queue: YnisonQueue): JsonObject = buildJsonObject {
        put("analytics_context", encodeAnalyticsContext(queue.analyticsContext))
        when (queue) {
            is YnisonQueue.EmptyQueue -> {
                put("empty_queue", buildJsonObject {})
            }
            is YnisonQueue.WaveQueue -> {
                put(
                    "wave_queue",
                    buildJsonObject {
                        put("current_playable_index", queue.currentPlayableIndex)
                        put("live_playable_index", queue.livePlayableIndex)
                        put(
                            "playable_list",
                            buildJsonArray { queue.playableList.forEach { add(encodeTrackPlayable(it)) } },
                        )
                        queue.waveEntity?.let { put("wave_entity", encodeWaveEntity(it)) }
                        put(
                            "track_sources",
                            buildJsonArray {
                                for (entry in queue.trackSources) {
                                    add(
                                        buildJsonObject {
                                            put("key", entry.key)
                                            put("track_source", encodeTrackSource(entry.source))
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }
            is YnisonQueue.GenerativeQueue -> {
                put(
                    "generative_queue",
                    buildJsonObject {
                        put("id", queue.id)
                        put(
                            "playable",
                            buildJsonObject {
                                put("id", queue.playableId)
                                put("analytics_context", encodeAnalyticsContext(queue.analyticsContext))
                            },
                        )
                    },
                )
            }
            is YnisonQueue.FmRadioQueue -> {
                put(
                    "fm_radio_queue",
                    buildJsonObject {
                        put("id", queue.id)
                        put(
                            "playable",
                            buildJsonObject {
                                put("id", queue.playableId)
                                put("analytics_context", encodeAnalyticsContext(queue.analyticsContext))
                            },
                        )
                    },
                )
            }
            is YnisonQueue.VideoWaveQueue -> {
                put(
                    "video_wave_queue",
                    buildJsonObject {
                        put("id", queue.id)
                        put("current_playable_index", queue.currentPlayableIndex)
                        put(
                            "playable_list",
                            buildJsonArray {
                                queue.clipIds.forEach { clipId ->
                                    add(
                                        buildJsonObject {
                                            put("clip_id", clipId)
                                            put("video_clip_source_key", 0)
                                        },
                                    )
                                }
                            },
                        )
                        put("video_clip_sources", buildJsonArray {})
                    },
                )
            }
        }
    }

    private fun encodePlayerState(state: YnisonPlayerState): JsonObject = buildJsonObject {
        put("playing_status", encodePlayingStatus(state.playingStatus))
        put("queue", encodeQueue(state.queue))
        put("options", encodePlayerOptions(state.options))
        put("fallback_meta", encodeFallbackMeta(state.fallbackMeta))
    }

    private fun encodePlayerStateUpdate(
        version: YnisonStateVersion,
        command: YnisonPlayerStateUpdateKind,
    ): JsonObject = buildJsonObject {
        put("version", encodeVersion(version))
        when (command) {
            is YnisonPlayerStateUpdateKind.UpdatePlayingStatus -> {
                put("update_playing_status", encodePlayingStatus(command.status))
            }
            is YnisonPlayerStateUpdateKind.UpdateOptions -> {
                put("update_options", encodePlayerOptions(command.options))
            }
            is YnisonPlayerStateUpdateKind.UpdateState -> {
                put("update_state", encodePlayerState(command.state))
            }
        }
    }

    private fun encodePhonotekaStartOptions(options: PhonotekaStartOptions): JsonObject = buildJsonObject {
        options.startIndex?.let { put("initial_index", it) }
        put("repeat_mode", options.repeatMode.wireName)
        put(
            "shuffle_mode",
            if (options.shuffle) {
                YnisonShuffleMode.SHUFFLE_MODE_ON.wireName
            } else {
                YnisonShuffleMode.SHUFFLE_MODE_OFF_BY_DEFAULT.wireName
            },
        )
    }

    private fun encodePlaybackStartRequest(
        analyticsContext: YnisonAnalyticsContext,
        request: YnisonPlaybackStartRequest,
    ): JsonObject = buildJsonObject {
        put("analytics_context", encodeAnalyticsContext(analyticsContext))
        when (request) {
            is YnisonPlaybackStartRequest.PlayAlbum -> {
                put(
                    "play_album",
                    buildJsonObject {
                        put(
                            "album",
                            buildJsonObject {
                                put("id", request.albumId)
                                put("type", request.albumType.wireName)
                            },
                        )
                        put("start_options", encodePhonotekaStartOptions(request.options))
                    },
                )
            }
            is YnisonPlaybackStartRequest.PlayPlaylist -> {
                put(
                    "play_playlist",
                    buildJsonObject {
                        put(
                            "playlist",
                            buildJsonObject {
                                put("id", request.playlistId)
                                request.filter?.let { put("filter", it) }
                            },
                        )
                        put("start_options", encodePhonotekaStartOptions(request.options))
                    },
                )
            }
            is YnisonPlaybackStartRequest.PlayArtist -> {
                put(
                    "play_artist",
                    buildJsonObject {
                        put("artist", buildJsonObject { put("id", request.artistId) })
                        put("start_options", encodePhonotekaStartOptions(request.options))
                    },
                )
            }
            is YnisonPlaybackStartRequest.PlayWave -> {
                put(
                    "play_wave",
                    buildJsonObject {
                        put("seeds", buildJsonArray { request.seeds.forEach { add(JsonPrimitive(it)) } })
                        put(
                            "playable_list",
                            buildJsonArray {
                                request.startTrackId?.takeIf { it.isNotBlank() }?.let { tid ->
                                    add(encodeTrackRef(YnisonTrackRef(id = tid)))
                                }
                            },
                        )
                        put("recommended_playables", buildJsonArray {})
                        put("repeat_mode", YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT.wireName)
                        put("shuffle_mode", YnisonShuffleMode.SHUFFLE_MODE_OFF_BY_DEFAULT.wireName)
                        when (request.startType) {
                            WaveStartType.START_FROM_RECOMMENDED_TRACK -> put("start_from_recommended_track", buildJsonObject {})
                            WaveStartType.START_FROM_LAST_PLAYABLE -> put("start_from_last_playable", buildJsonObject {})
                            WaveStartType.START_FROM_INDEX -> put(
                                "start_from_index",
                                buildJsonObject {
                                    put("initial_index", 0)
                                    put("live_index", 0)
                                },
                            )
                            WaveStartType.UNSPECIFIED -> Unit
                        }
                    },
                )
            }
            is YnisonPlaybackStartRequest.PlayGenerative -> {
                put("play_generative", buildJsonObject { put("stream_name", request.id) })
            }
            is YnisonPlaybackStartRequest.PlayVideoClips -> {
                put(
                    "play_video_clips",
                    buildJsonObject {
                        put("queue_kind", "")
                        put("video_clip_ids", buildJsonArray { request.clipIds.forEach { add(JsonPrimitive(it)) } })
                        put("initial_index", request.startIndex)
                    },
                )
            }
            is YnisonPlaybackStartRequest.PlayFmRadio -> {
                put("play_fm_radio", buildJsonObject { put("stream_slug", request.id) })
            }
        }
    }

    private fun encodePlayerCommandRequest(
        expectedRevision: String,
        command: YnisonPlayerCommand,
    ): JsonObject = buildJsonObject {
        put("expected_revision", expectedRevision)
        when (command) {
            YnisonPlayerCommand.Play -> put("play", buildJsonObject {})
            YnisonPlayerCommand.Pause -> put("pause", buildJsonObject {})
            YnisonPlayerCommand.Next -> put("next", buildJsonObject {})
            is YnisonPlayerCommand.Prev -> put("prev", buildJsonObject { put("force", command.force) })
            is YnisonPlayerCommand.Seek -> put("seek", buildJsonObject { put("position_ms", command.positionMs.toString()) })
            is YnisonPlayerCommand.PlayItem -> put("play_item", buildJsonObject { put("index", command.index) })
            is YnisonPlayerCommand.SetRepeatMode -> put("set_repeat_mode", buildJsonObject { put("repeat_mode", command.repeatMode.wireName) })
            is YnisonPlayerCommand.SetShuffleMode -> put("set_shuffle_mode", buildJsonObject { put("shuffle_mode", command.shuffleMode.wireName) })
            is YnisonPlayerCommand.SetPlaybackSpeed -> put("set_playback_speed", buildJsonObject { put("speed", sanitizeSpeed(command.speed)) })
            is YnisonPlayerCommand.AddTracksToQueue -> {
                put(
                    "add_tracks_to_queue",
                    buildJsonObject {
                        put("tracks", buildJsonArray { command.tracks.forEach { add(encodeTrackRef(it)) } })
                        command.insertIndex?.let { put("insert_index", it) }
                        put("track_source", encodeTrackSource(command.trackSource))
                    },
                )
            }
            is YnisonPlayerCommand.MoveInQueue -> {
                put(
                    "move_in_queue",
                    buildJsonObject {
                        put("source_index", command.sourceIndex)
                        put("destination_index", command.destinationIndex)
                    },
                )
            }
            is YnisonPlayerCommand.RemoveFromQueue -> {
                put(
                    "remove_from_queue",
                    buildJsonObject {
                        put("indices", buildJsonArray { command.indices.forEach { add(JsonPrimitive(it)) } })
                    },
                )
            }
            is YnisonPlayerCommand.PerformPlaybackRequest -> {
                put("perform_playback_request", encodePlaybackStartRequest(command.analyticsContext, command.request))
            }
        }
    }

    // ---------- Inbound Decoding ----------

    fun decodeRedirect(raw: String): YnisonRedirectResponse {
        val obj = parseObject(raw) ?: error("ynison redirect: expected JSON object")
        val host = obj.field("host")?.asStringFlexible()?.trim().orEmpty()
        require(host.isNotEmpty()) { "ynison redirect: missing host" }
        val ticket = obj.field("redirect_ticket", "redirectTicket")?.asStringFlexible()?.trim().orEmpty()
        require(ticket.isNotEmpty()) { "ynison redirect: missing redirect_ticket" }
        val sessionId = obj.field("session_id", "sessionId")?.asLongFlexible() ?: 0L
        require(sessionId != 0L) { "ynison redirect: invalid session_id" }

        val keepAliveObj = obj.field("keep_alive_params", "keepAliveParams") as? JsonObject
        val keepAliveTime = keepAliveObj
            ?.field("keep_alive_time_seconds", "keepAliveTimeSeconds")
            ?.asIntFlexible()
            ?.takeIf { it > 0 } ?: 20
        val keepAliveTimeout = keepAliveObj
            ?.field("keep_alive_timeout_seconds", "keepAliveTimeoutSeconds")
            ?.asIntFlexible()
            ?.takeIf { it > 0 } ?: 20

        return YnisonRedirectResponse(
            host = host,
            redirectTicket = ticket,
            sessionId = sessionId,
            keepAliveParams = YnisonKeepAliveParams(
                keepAliveTimeSeconds = keepAliveTime,
                keepAliveTimeoutSeconds = keepAliveTimeout,
            ),
        )
    }

    fun decodeEvent(raw: String): YnisonV2Event? {
        val root = parseObject(raw) ?: return null
        val rootRid = root.field("rid")?.asStringFlexible().orEmpty()

        // Error frame at top-level or wrapped under "event"
        (root.field("error") as? JsonObject)?.let { errObj ->
            return YnisonV2Event.ServerError(decodeServerError(errObj, rootRid))
        }

        val container = (root.field("event") as? JsonObject) ?: root
        val rid = container.field("rid")?.asStringFlexible()?.takeIf { it.isNotEmpty() } ?: rootRid

        (container.field("error") as? JsonObject)?.let { errObj ->
            return YnisonV2Event.ServerError(decodeServerError(errObj, rid))
        }

        (container.field("active_device_update", "activeDeviceUpdate") as? JsonObject)?.let { activeUpdateObj ->
            val fullObj = (activeUpdateObj.field("full_state", "fullState") as? JsonObject) ?: activeUpdateObj
            return YnisonV2Event.FullState(
                rid = rid,
                fullState = decodeFullState(fullObj),
                isHandover = true,
            )
        }

        (container.field("full_state", "fullState") as? JsonObject)?.let { fullObj ->
            val isHandover = container.field("is_handover", "isHandover")?.asBoolFlexible()
                ?: fullObj.field("is_handover", "isHandover")?.asBoolFlexible()
                ?: false
            return YnisonV2Event.FullState(
                rid = rid,
                fullState = decodeFullState(fullObj),
                isHandover = isHandover,
            )
        }

        (container.field(
            "forwarded_player_state_command",
            "forwardedPlayerStateCommand",
            "player_state_update",
            "playerStateUpdate",
        ) as? JsonObject)?.let { stateCmdObj ->
            val decoded = decodeForwardedStateCommand(rid, stateCmdObj)
            if (decoded != null) return decoded
        }

        (container.field(
            "forwarded_player_command",
            "forwardedPlayerCommand",
            "player_command",
            "playerCommand",
        ) as? JsonObject)?.let { playerCmdObj ->
            val decoded = decodeForwardedPlayerCommand(rid, playerCmdObj)
            if (decoded != null) return decoded
        }

        (container.field(
            "device_states_update",
            "deviceStatesUpdate",
            "devices_update",
            "devicesUpdate",
        ) as? JsonObject)?.let { devUpdateObj ->
            val devicesArr = devUpdateObj.field("devices", "device_states", "deviceStates") as? JsonArray
            val devices = devicesArr?.mapNotNull { (it as? JsonObject)?.let(::decodeDevice) }.orEmpty()
            return YnisonV2Event.DeviceStatesUpdate(rid = rid, devices = devices)
        }

        return null
    }

    private fun decodeFullState(obj: JsonObject): YnisonFullState {
        val playerStateObj = obj.field("player_state", "playerState") as? JsonObject
        val snapshot = if (playerStateObj != null) {
            decodePlayerStateSnapshot(playerStateObj)
        } else {
            YnisonPlayerStateSnapshot(
                state = YnisonPlayerState(
                    playingStatus = YnisonPlayingStatus(0L, 0L, paused = true),
                    queue = YnisonQueue.EmptyQueue,
                ),
                version = YnisonStateVersion("", 0L),
            )
        }
        val devicesArr = obj.field("devices") as? JsonArray
        val devices = devicesArr?.mapNotNull { (it as? JsonObject)?.let(::decodeDevice) }.orEmpty()
        val activeDeviceId = obj.field("active_device_id", "activeDeviceId")
            ?.asStringFlexible()
            ?.takeIf { it.isNotEmpty() }
        return YnisonFullState(
            playerState = snapshot,
            devices = devices,
            activeDeviceId = activeDeviceId,
        )
    }

    private fun decodeDevice(obj: JsonObject): YnisonDevice {
        val infoObj = obj.field("info") as? JsonObject
        val capObj = obj.field("capabilities") as? JsonObject
        val volumeInfoObj = obj.field("volume_info", "volumeInfo") as? JsonObject
        val volume = obj.field("volume")?.asDoubleFlexible()
            ?: volumeInfoObj?.field("volume")?.asDoubleFlexible()
            ?: 0.0
        val info = YnisonDeviceInfo(
            deviceId = infoObj?.field("device_id", "deviceId")?.asStringFlexible().orEmpty(),
            title = infoObj?.field("title")?.asStringFlexible().orEmpty(),
            type = YnisonDeviceType.fromWire(infoObj?.field("type")?.asStringFlexible()),
            appName = infoObj?.field("app_name", "appName")?.asStringFlexible().orEmpty(),
            appVersion = infoObj?.field("app_version", "appVersion")?.asStringFlexible().orEmpty(),
        )
        val caps = YnisonDeviceCapabilities(
            canBePlayer = capObj?.field("can_be_player", "canBePlayer")?.asBoolFlexible() ?: false,
            canBeRemoteController = capObj?.field("can_be_remote_controller", "canBeRemoteController")?.asBoolFlexible() ?: false,
            canBeVolumeControlled = capObj?.field("can_be_volume_controlled", "canBeVolumeControlled")?.asBoolFlexible() ?: false,
        )
        val sessionObj = obj.field("session") as? JsonObject
        val sessionId = sessionObj?.field("id")?.asLongFlexible()
            ?: obj.field("session_id", "sessionId")?.asLongFlexible()
            ?: 0L
        return YnisonDevice(
            info = info,
            capabilities = caps,
            volume = volume,
            sessionId = sessionId,
            isOffline = obj.field("is_offline", "isOffline")?.asBoolFlexible() ?: false,
        )
    }

    private fun decodePlayerStateSnapshot(obj: JsonObject): YnisonPlayerStateSnapshot {
        val stateObj = (obj.field("state") as? JsonObject) ?: obj
        val versionObj = obj.field("version") as? JsonObject
        return YnisonPlayerStateSnapshot(
            state = decodePlayerState(stateObj),
            version = decodeVersion(versionObj),
        )
    }

    private fun decodeVersion(obj: JsonObject?): YnisonStateVersion = YnisonStateVersion(
        revision = obj?.field("revision")?.asStringFlexible().orEmpty(),
        actionTimestampMs = obj?.field("action_timestamp_ms", "actionTimestampMs")?.asLongFlexible() ?: 0L,
    )

    private fun decodePlayerState(obj: JsonObject): YnisonPlayerState {
        val statusObj = obj.field("playing_status", "playingStatus", "status") as? JsonObject
        val queueObj = obj.field("queue", "player_queue", "playerQueue") as? JsonObject
        val optionsObj = obj.field("options") as? JsonObject
        val fallbackObj = obj.field("fallback_meta", "fallbackMeta") as? JsonObject
        return YnisonPlayerState(
            playingStatus = decodePlayingStatus(statusObj),
            queue = decodeQueue(queueObj),
            options = decodePlayerOptions(optionsObj),
            fallbackMeta = decodeFallbackMeta(fallbackObj),
        )
    }

    private fun decodePlayingStatus(obj: JsonObject?): YnisonPlayingStatus = YnisonPlayingStatus(
        progressMs = obj?.field("progress_ms", "progressMs")?.asLongFlexible() ?: 0L,
        durationMs = obj?.field("duration_ms", "durationMs")?.asLongFlexible() ?: 0L,
        paused = obj?.field("paused")?.asBoolFlexible() ?: true,
        playbackSpeed = sanitizeSpeed(obj?.field("playback_speed", "playbackSpeed")?.asDoubleFlexible() ?: 1.0),
    )

    private fun decodePlayerOptions(obj: JsonObject?): YnisonPlayerOptions {
        if (obj == null) return YnisonPlayerOptions()
        val repeatMode = YnisonRepeatMode.fromWire(obj.field("repeat_mode", "repeatMode")?.asStringFlexible())
        val shuffleObj = obj.field("shuffle") as? JsonObject
        val shuffleArr = (shuffleObj?.field("playable_indices", "playableIndices")
            ?: obj.field("shuffle_indices", "shuffleIndices")) as? JsonArray
        val shuffleIndices = shuffleArr?.mapNotNull { it.asIntFlexible() }
        return YnisonPlayerOptions(repeatMode = repeatMode, shuffleIndices = shuffleIndices)
    }

    private fun decodeFallbackMeta(obj: JsonObject?): YnisonFallbackMeta = YnisonFallbackMeta(
        title = obj?.field("title")?.asStringFlexible().orEmpty(),
        coverUrl = obj?.field("cover_url", "coverUrl")?.asStringFlexible(),
    )

    private fun decodeAnalyticsContext(obj: JsonObject?): YnisonAnalyticsContext = YnisonAnalyticsContext(
        from = obj?.field("from")?.asStringFlexible()?.takeIf { it.isNotEmpty() } ?: "yawave",
        navigationId = obj?.field("navigation_id", "navigationId")?.asStringFlexible(),
        playbackActionId = obj?.field("playback_action_id", "playbackActionId")?.asStringFlexible(),
    )

    private fun decodeTrackRef(obj: JsonObject?): YnisonTrackRef = YnisonTrackRef(
        id = obj?.field("id")?.asStringFlexible().orEmpty(),
        albumId = obj?.field("album_id", "albumId")?.asStringFlexible(),
    )

    private fun decodeTrackPlayable(obj: JsonObject): YnisonTrackPlayable {
        val trackObj = (obj.field("track") as? JsonObject) ?: obj
        return YnisonTrackPlayable(
            track = decodeTrackRef(trackObj),
            batchId = obj.field("batch_id", "batchId")?.asStringFlexible(),
            trackSourceKey = obj.field("track_source_key", "trackSourceKey")?.asIntFlexible() ?: 0,
        )
    }

    private fun decodePhonotekaEntity(obj: JsonObject): YnisonPhonotekaEntity {
        (obj.field("artist") as? JsonObject)?.let {
            return YnisonPhonotekaEntity.Artist(id = it.field("id")?.asStringFlexible().orEmpty())
        }
        (obj.field("playlist") as? JsonObject)?.let {
            return YnisonPhonotekaEntity.Playlist(
                id = it.field("id")?.asStringFlexible().orEmpty(),
                filter = it.field("filter")?.asStringFlexible(),
            )
        }
        (obj.field("album") as? JsonObject)?.let {
            return YnisonPhonotekaEntity.Album(
                id = it.field("id")?.asStringFlexible().orEmpty(),
                type = YnisonAlbumType.fromWire(it.field("type")?.asStringFlexible()),
            )
        }
        (obj.field("source_track", "sourceTrack") as? JsonObject)?.let {
            return YnisonPhonotekaEntity.SourceTrack(
                id = it.field("id")?.asStringFlexible().orEmpty(),
                title = it.field("title")?.asStringFlexible().orEmpty(),
            )
        }
        return YnisonPhonotekaEntity.SourceTrack(id = obj.field("id")?.asStringFlexible().orEmpty())
    }

    private fun decodeTrackSource(obj: JsonObject): YnisonTrackSource {
        val outerAnalytics = obj.field("analytics_context", "analyticsContext") as? JsonObject
        (obj.field("wave_source", "waveSource") as? JsonObject)?.let { ws ->
            val seeds = (ws.field("seeds") as? JsonArray)?.mapNotNull { it.asStringFlexible() }.orEmpty()
            val analyticsObj = outerAnalytics ?: (ws.field("analytics_context", "analyticsContext") as? JsonObject)
            return YnisonTrackSource.WaveSource(
                seeds = seeds,
                sourceType = YnisonSourceType.fromWire(ws.field("source_type", "sourceType")?.asStringFlexible()),
                analyticsContext = decodeAnalyticsContext(analyticsObj),
            )
        }
        val ps = (obj.field("phonoteka_source", "phonotekaSource") as? JsonObject) ?: obj
        val entityObj = (ps.field("entity") as? JsonObject) ?: ps
        val analyticsObj = outerAnalytics ?: (ps.field("analytics_context", "analyticsContext") as? JsonObject)
        return YnisonTrackSource.PhonotekaSource(
            entity = decodePhonotekaEntity(entityObj),
            entityContext = YnisonEntityContext.fromWire(ps.field("entity_context", "entityContext")?.asStringFlexible()),
            analyticsContext = decodeAnalyticsContext(analyticsObj),
        )
    }

    private fun decodeWaveEntity(obj: JsonObject): YnisonWaveEntity = YnisonWaveEntity(
        sessionId = obj.field("session_id", "sessionId")?.asStringFlexible().orEmpty(),
        seeds = (obj.field("seeds") as? JsonArray)?.mapNotNull { it.asStringFlexible() }.orEmpty(),
        nextRecommendedPlayable = (obj.field("next_recommended_playable", "nextRecommendedPlayable") as? JsonObject)
            ?.let(::decodeTrackPlayable),
    )

    private fun decodeQueue(obj: JsonObject?): YnisonQueue {
        if (obj == null) return YnisonQueue.EmptyQueue
        val analytics = decodeAnalyticsContext(obj.field("analytics_context", "analyticsContext") as? JsonObject)

        (obj.field("wave_queue", "waveQueue") as? JsonObject)?.let { wq ->
            val list = (wq.field("playable_list", "playableList") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::decodeTrackPlayable) }
                .orEmpty()
            val sources = (wq.field("track_sources", "trackSources") as? JsonArray)
                ?.mapNotNull { elem ->
                    val entryObj = elem as? JsonObject ?: return@mapNotNull null
                    val key = entryObj.field("key")?.asIntFlexible() ?: 0
                    val srcObj = entryObj.field("track_source", "trackSource", "source") as? JsonObject ?: return@mapNotNull null
                    YnisonTrackSourceEntry(key = key, source = decodeTrackSource(srcObj))
                }
                .orEmpty()
            return YnisonQueue.WaveQueue(
                currentPlayableIndex = wq.field("current_playable_index", "currentPlayableIndex")?.asIntFlexible() ?: -1,
                livePlayableIndex = wq.field("live_playable_index", "livePlayableIndex")?.asIntFlexible() ?: list.size,
                playableList = list,
                waveEntity = (wq.field("wave_entity", "waveEntity") as? JsonObject)?.let(::decodeWaveEntity),
                trackSources = sources,
                analyticsContext = analytics,
            )
        }

        (obj.field("generative_queue", "generativeQueue") as? JsonObject)?.let { gq ->
            val playableObj = gq.field("playable") as? JsonObject
            val playableId = playableObj?.field("id")?.asStringFlexible()
                ?: gq.field("playable_id", "playableId")?.asStringFlexible().orEmpty()
            return YnisonQueue.GenerativeQueue(
                id = gq.field("id")?.asStringFlexible().orEmpty(),
                playableId = playableId,
                analyticsContext = analytics,
            )
        }

        (obj.field("fm_radio_queue", "fmRadioQueue") as? JsonObject)?.let { fq ->
            val playableObj = fq.field("playable") as? JsonObject
            val playableId = playableObj?.field("id")?.asStringFlexible()
                ?: fq.field("playable_id", "playableId")?.asStringFlexible().orEmpty()
            return YnisonQueue.FmRadioQueue(
                id = fq.field("id")?.asStringFlexible().orEmpty(),
                playableId = playableId,
                analyticsContext = analytics,
            )
        }

        (obj.field("video_wave_queue", "videoWaveQueue") as? JsonObject)?.let { vq ->
            val clipIds = (vq.field("playable_list", "playableList") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.field("clip_id", "clipId")?.asStringFlexible() }
                ?.takeIf { it.isNotEmpty() }
                ?: (vq.field("clip_ids", "clipIds") as? JsonArray)?.mapNotNull { it.asStringFlexible() }.orEmpty()
            return YnisonQueue.VideoWaveQueue(
                id = vq.field("id")?.asStringFlexible().orEmpty(),
                currentPlayableIndex = vq.field("current_playable_index", "currentPlayableIndex")?.asIntFlexible() ?: 0,
                clipIds = clipIds,
                analyticsContext = analytics,
            )
        }

        return YnisonQueue.EmptyQueue
    }

    private fun decodeForwardedStateCommand(
        rid: String,
        obj: JsonObject,
    ): YnisonV2Event.ForwardedPlayerStateCommand? {
        val version = decodeVersion(obj.field("version") as? JsonObject)
        val kind: YnisonPlayerStateUpdateKind = when {
            obj.field("update_playing_status", "updatePlayingStatus") is JsonObject -> {
                YnisonPlayerStateUpdateKind.UpdatePlayingStatus(
                    decodePlayingStatus(obj.field("update_playing_status", "updatePlayingStatus") as JsonObject),
                )
            }
            obj.field("update_options", "updateOptions") is JsonObject -> {
                YnisonPlayerStateUpdateKind.UpdateOptions(
                    decodePlayerOptions(obj.field("update_options", "updateOptions") as JsonObject),
                )
            }
            obj.field("update_state", "updateState") is JsonObject -> {
                YnisonPlayerStateUpdateKind.UpdateState(
                    decodePlayerState(obj.field("update_state", "updateState") as JsonObject),
                )
            }
            else -> return null
        }
        return YnisonV2Event.ForwardedPlayerStateCommand(rid = rid, version = version, command = kind)
    }

    private fun decodeForwardedPlayerCommand(
        rid: String,
        obj: JsonObject,
    ): YnisonV2Event.ForwardedPlayerCommand? {
        val expectedRevision = obj.field("expected_revision", "expectedRevision")?.asStringFlexible().orEmpty()
        val cmdObj = (obj.field("command") as? JsonObject) ?: obj
        val command: YnisonPlayerCommand = when {
            cmdObj.field("play") != null -> YnisonPlayerCommand.Play
            cmdObj.field("pause") != null -> YnisonPlayerCommand.Pause
            cmdObj.field("next") != null -> YnisonPlayerCommand.Next
            cmdObj.field("prev") != null -> {
                val prevObj = cmdObj.field("prev") as? JsonObject
                YnisonPlayerCommand.Prev(force = prevObj?.field("force")?.asBoolFlexible() ?: false)
            }
            cmdObj.field("seek") is JsonObject -> {
                val seekObj = cmdObj.field("seek") as JsonObject
                YnisonPlayerCommand.Seek(
                    positionMs = seekObj.field("position_ms", "positionMs")?.asLongFlexible() ?: 0L,
                )
            }
            cmdObj.field("play_item", "playItem") is JsonObject -> {
                val itemObj = cmdObj.field("play_item", "playItem") as JsonObject
                YnisonPlayerCommand.PlayItem(index = itemObj.field("index")?.asIntFlexible() ?: 0)
            }
            cmdObj.field("set_repeat_mode", "setRepeatMode") is JsonObject -> {
                val rObj = cmdObj.field("set_repeat_mode", "setRepeatMode") as JsonObject
                YnisonPlayerCommand.SetRepeatMode(
                    YnisonRepeatMode.fromWire(rObj.field("repeat_mode", "repeatMode")?.asStringFlexible()),
                )
            }
            cmdObj.field("set_shuffle_mode", "setShuffleMode") is JsonObject -> {
                val sObj = cmdObj.field("set_shuffle_mode", "setShuffleMode") as JsonObject
                YnisonPlayerCommand.SetShuffleMode(
                    YnisonShuffleMode.fromWire(sObj.field("shuffle_mode", "shuffleMode")?.asStringFlexible()),
                )
            }
            cmdObj.field("set_playback_speed", "setPlaybackSpeed") is JsonObject -> {
                val spObj = cmdObj.field("set_playback_speed", "setPlaybackSpeed") as JsonObject
                YnisonPlayerCommand.SetPlaybackSpeed(
                    sanitizeSpeed(spObj.field("speed")?.asDoubleFlexible() ?: 1.0),
                )
            }
            cmdObj.field("add_tracks_to_queue", "addTracksToQueue") is JsonObject -> {
                val addObj = cmdObj.field("add_tracks_to_queue", "addTracksToQueue") as JsonObject
                val tracks = (addObj.field("tracks") as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.let(::decodeTrackRef) }
                    .orEmpty()
                val insertIndex = addObj.field("insert_index", "insertIndex")?.asIntFlexible()
                val srcObj = (addObj.field("track_source", "trackSource") as? JsonObject) ?: JsonObject(emptyMap())
                YnisonPlayerCommand.AddTracksToQueue(
                    tracks = tracks,
                    insertIndex = insertIndex,
                    trackSource = decodeTrackSource(srcObj),
                )
            }
            cmdObj.field("move_in_queue", "moveInQueue") is JsonObject -> {
                val mvObj = cmdObj.field("move_in_queue", "moveInQueue") as JsonObject
                YnisonPlayerCommand.MoveInQueue(
                    sourceIndex = mvObj.field("source_index", "sourceIndex")?.asIntFlexible() ?: 0,
                    destinationIndex = mvObj.field("destination_index", "destinationIndex")?.asIntFlexible() ?: 0,
                )
            }
            cmdObj.field("remove_from_queue", "removeFromQueue") is JsonObject -> {
                val rmObj = cmdObj.field("remove_from_queue", "removeFromQueue") as JsonObject
                val indices = (rmObj.field("indices") as? JsonArray)
                    ?.mapNotNull { it.asIntFlexible() }
                    .orEmpty()
                YnisonPlayerCommand.RemoveFromQueue(indices = indices)
            }
            cmdObj.field("perform_playback_request", "performPlaybackRequest") is JsonObject -> {
                val pObj = cmdObj.field("perform_playback_request", "performPlaybackRequest") as JsonObject
                val startReq = decodePlaybackStartRequest(pObj) ?: return null
                YnisonPlayerCommand.PerformPlaybackRequest(
                    analyticsContext = decodeAnalyticsContext(pObj.field("analytics_context", "analyticsContext") as? JsonObject),
                    request = startReq,
                )
            }
            else -> return null
        }
        return YnisonV2Event.ForwardedPlayerCommand(
            rid = rid,
            expectedRevision = expectedRevision,
            command = command,
        )
    }

    private fun decodePhonotekaStartOptions(obj: JsonObject?): PhonotekaStartOptions {
        val shuffleModeRaw = obj?.field("shuffle_mode", "shuffleMode")?.asStringFlexible()
        val shuffle = if (shuffleModeRaw != null) {
            YnisonShuffleMode.fromWire(shuffleModeRaw) == YnisonShuffleMode.SHUFFLE_MODE_ON
        } else {
            obj?.field("shuffle")?.asBoolFlexible() ?: false
        }
        return PhonotekaStartOptions(
            startTrackId = obj?.field("start_track_id", "startTrackId")?.asStringFlexible(),
            startIndex = obj?.field("initial_index", "initialIndex", "start_index", "startIndex")?.asIntFlexible(),
            shuffle = shuffle,
            repeatMode = YnisonRepeatMode.fromWire(obj?.field("repeat_mode", "repeatMode")?.asStringFlexible()),
            entityContext = YnisonEntityContext.fromWire(obj?.field("entity_context", "entityContext")?.asStringFlexible()),
        )
    }

    private fun decodePlaybackStartRequest(obj: JsonObject): YnisonPlaybackStartRequest? {
        (obj.field("play_album", "playAlbum") as? JsonObject)?.let {
            val albumObj = it.field("album") as? JsonObject
            return YnisonPlaybackStartRequest.PlayAlbum(
                albumId = albumObj?.field("id")?.asStringFlexible()
                    ?: it.field("album_id", "albumId")?.asStringFlexible().orEmpty(),
                albumType = YnisonAlbumType.fromWire(
                    albumObj?.field("type")?.asStringFlexible()
                        ?: it.field("album_type", "albumType")?.asStringFlexible(),
                ),
                options = decodePhonotekaStartOptions(
                    it.field("start_options", "startOptions", "options") as? JsonObject,
                ),
            )
        }
        (obj.field("play_playlist", "playPlaylist") as? JsonObject)?.let {
            val plObj = it.field("playlist") as? JsonObject
            return YnisonPlaybackStartRequest.PlayPlaylist(
                playlistId = plObj?.field("id")?.asStringFlexible()
                    ?: it.field("playlist_id", "playlistId")?.asStringFlexible().orEmpty(),
                filter = plObj?.field("filter")?.asStringFlexible()
                    ?: it.field("filter")?.asStringFlexible(),
                options = decodePhonotekaStartOptions(
                    it.field("start_options", "startOptions", "options") as? JsonObject,
                ),
            )
        }
        (obj.field("play_artist", "playArtist") as? JsonObject)?.let {
            val artObj = it.field("artist") as? JsonObject
            return YnisonPlaybackStartRequest.PlayArtist(
                artistId = artObj?.field("id")?.asStringFlexible()
                    ?: it.field("artist_id", "artistId")?.asStringFlexible().orEmpty(),
                options = decodePhonotekaStartOptions(
                    it.field("start_options", "startOptions", "options") as? JsonObject,
                ),
            )
        }
        (obj.field("play_wave", "playWave") as? JsonObject)?.let {
            val playableTrackId = (it.field("playable_list", "playableList") as? JsonArray)
                ?.firstOrNull()
                ?.let { el -> (el as? JsonObject)?.field("id")?.asStringFlexible() }
            val startType = when {
                it.field("start_from_recommended_track", "startFromRecommendedTrack") != null -> WaveStartType.START_FROM_RECOMMENDED_TRACK
                it.field("start_from_last_playable", "startFromLastPlayable") != null -> WaveStartType.START_FROM_LAST_PLAYABLE
                it.field("start_from_index", "startFromIndex") != null -> WaveStartType.START_FROM_INDEX
                else -> WaveStartType.fromWire(it.field("start_type", "startType")?.asStringFlexible())
            }
            return YnisonPlaybackStartRequest.PlayWave(
                seeds = (it.field("seeds") as? JsonArray)?.mapNotNull { s -> s.asStringFlexible() }.orEmpty(),
                sessionId = it.field("session_id", "sessionId")?.asStringFlexible(),
                startTrackId = it.field("start_track_id", "startTrackId")?.asStringFlexible() ?: playableTrackId,
                startType = startType,
            )
        }
        (obj.field("play_generative", "playGenerative") as? JsonObject)?.let {
            return YnisonPlaybackStartRequest.PlayGenerative(
                id = it.field("stream_name", "streamName", "id")?.asStringFlexible().orEmpty(),
            )
        }
        (obj.field("play_video_clips", "playVideoClips") as? JsonObject)?.let {
            return YnisonPlaybackStartRequest.PlayVideoClips(
                clipIds = (it.field("video_clip_ids", "videoClipIds", "clip_ids", "clipIds") as? JsonArray)
                    ?.mapNotNull { c -> c.asStringFlexible() }
                    .orEmpty(),
                startIndex = it.field("initial_index", "initialIndex", "start_index", "startIndex")?.asIntFlexible() ?: 0,
            )
        }
        (obj.field("play_fm_radio", "playFmRadio") as? JsonObject)?.let {
            return YnisonPlaybackStartRequest.PlayFmRadio(
                id = it.field("stream_slug", "streamSlug", "id")?.asStringFlexible().orEmpty(),
            )
        }
        return null
    }

    private fun decodeServerError(errObj: JsonObject, fallbackRid: String): YnisonServerError {
        val merged = linkedMapOf<String, JsonElement>()

        fun collectObject(obj: JsonObject) {
            for ((k, v) in obj) {
                merged[k.lowercase()] = v
            }
        }

        // Merge top-level error fields first, then extra_headers and details case-insensitively
        collectObject(errObj)

        val extraHeaders = errObj.field("extra_headers", "extraHeaders")
        when (extraHeaders) {
            is JsonObject -> collectObject(extraHeaders)
            is JsonArray -> {
                for (item in extraHeaders) {
                    val o = item as? JsonObject ?: continue
                    val key = o.field("key", "name")?.asStringFlexible()?.lowercase()
                    val value = o.field("value")
                    if (key != null && value != null) merged[key] = value
                }
            }
            else -> Unit
        }

        val details = errObj.field("details")
        when (details) {
            is JsonObject -> collectObject(details)
            is JsonArray -> {
                for (item in details) {
                    if (item is JsonObject) collectObject(item)
                }
            }
            else -> Unit
        }

        fun lookup(vararg keys: String): JsonElement? {
            for (k in keys) {
                merged[k.lowercase()]?.let { return it }
            }
            return null
        }

        val message = errObj.field("message")?.asStringFlexible().orEmpty()
        val grpcCode = errObj.field("grpc_code", "grpcCode", "code")?.asIntFlexible()
        val httpCode = errObj.field("http_code", "httpCode")?.asIntFlexible()
        val ynisonErrorCode = lookup("ynison-error-code", "ynison_error_code", "ynisonErrorCode", "error_code", "errorCode")
            ?.asStringFlexible()
        val backoffElem = lookup("ynison-backoff-millis", "ynison_backoff_millis", "backoff_millis", "backoffMillis")
        val backoffMillis = parseBackoffMillis(backoffElem)
        val goAwaySeconds = lookup(
            "ynison-go-away-for-seconds",
            "ynison_go_away_for_seconds",
            "go_away_for_seconds",
            "goAwaySeconds",
        )?.asLongFlexible() ?: 0L
        val contractCode = lookup("contract_code", "contractCode", "ynison-contract-code")?.asStringFlexible()
        val reason = lookup("reason", "ynison-reason")?.asStringFlexible()
        val commandApplied = lookup("command_applied", "commandApplied")?.asBoolFlexible()
        val rid = errObj.field("rid")?.asStringFlexible()?.takeIf { it.isNotEmpty() } ?: fallbackRid

        return YnisonServerError(
            message = message,
            grpcCode = grpcCode,
            httpCode = httpCode,
            ynisonErrorCode = ynisonErrorCode,
            backoffMillis = backoffMillis,
            goAwaySeconds = goAwaySeconds,
            contractCode = contractCode,
            reason = reason,
            commandApplied = commandApplied,
            rid = rid,
        )
    }

    private fun parseBackoffMillis(elem: JsonElement?): List<Long> = when (elem) {
        is JsonArray -> elem.mapNotNull { it.asLongFlexible() }
        is JsonPrimitive -> {
            val content = elem.content.trim()
            if (content.isEmpty()) {
                emptyList()
            } else {
                content.split(':', ',', ';', ' ')
                    .mapNotNull { it.trim().toLongOrNull() }
            }
        }
        else -> emptyList()
    }

    // ---------- Log Scrubbing ----------

    private val oauthRegex = Regex("""(?i)(OAuth\s+)([^\s"',;]+)""")
    private val bearerProtocolRegex = Regex("""(?i)(Bearer,\s*v2,\s*)([^\s"']+)""")
    private val wsProtocolHeaderRegex = Regex("""(?i)(Sec-WebSocket-Protocol\s*[:=]\s*)([^\r\n]+)""")
    private val ticketJsonRegex = Regex("""("(?:redirect_ticket|redirectTicket|Ynison-Redirect-Ticket)"\s*:\s*")([^"]*)(")""")
    private val ticketQueryRegex = Regex("""(?i)(redirect_ticket=)([^&\s]+)""")

    fun scrubSensitiveText(raw: String): String {
        var out = raw
        out = oauthRegex.replace(out) { "${it.groupValues[1]}<redacted>" }
        out = bearerProtocolRegex.replace(out) { "${it.groupValues[1]}<redacted>" }
        out = wsProtocolHeaderRegex.replace(out) { "${it.groupValues[1]}<redacted>" }
        out = ticketJsonRegex.replace(out) { "${it.groupValues[1]}<redacted>${it.groupValues[3]}" }
        out = ticketQueryRegex.replace(out) { "${it.groupValues[1]}<redacted>" }
        return out
    }

    // ---------- Internal JSON & Encoding Helpers ----------

    private fun encodeJson(element: JsonElement): String =
        json.encodeToString(JsonElement.serializer(), element)

    private fun parseObject(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun JsonObject.field(vararg names: String): JsonElement? {
        for (name in names) {
            val value = this[name]
            if (value != null && value !is JsonNull) return value
        }
        return null
    }

    private fun JsonElement.asStringFlexible(): String? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.content
    }

    private fun JsonElement.asLongFlexible(): Long? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.longOrNull ?: p.content.trim().toLongOrNull()
    }

    private fun JsonElement.asIntFlexible(): Int? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.intOrNull ?: p.content.trim().toIntOrNull()
    }

    private fun JsonElement.asDoubleFlexible(): Double? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.doubleOrNull ?: p.content.trim().toDoubleOrNull()
    }

    private fun JsonElement.asBoolFlexible(): Boolean? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.booleanOrNull ?: when (p.content.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun percentEncode(input: String): String {
        val bytes = input.encodeToByteArray()
        val hex = "0123456789ABCDEF"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val c = b.toInt() and 0xff
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append(hex[c ushr 4])
                sb.append(hex[c and 0x0f])
            }
        }
        return sb.toString()
    }
}
