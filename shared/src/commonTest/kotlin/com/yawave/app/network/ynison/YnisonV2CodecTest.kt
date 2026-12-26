package com.yawave.app.network.ynison

import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.HttpClientFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class YnisonV2CodecTest {

    private val json = HttpClientFactory.json

    @Test
    fun deriveDeviceIdIsDeterministic16Hex() {
        val id = YnisonV2Codec.deriveYnisonDeviceId("install-abc-123")
        assertEquals(16, id.length)
        assertEquals(ApiCrypto.sha256Hex("yawave-ynison:install-abc-123").take(16), id)
        assertEquals(id, YnisonV2Codec.deriveYnisonDeviceId("install-abc-123"))
    }

    @Test
    fun generateUuidV4MatchesRfc4122() {
        val uuid = YnisonV2Codec.generateUuidV4(Random(42))
        val regex = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        assertTrue(regex.matches(uuid), "Invalid UUID v4: $uuid")
    }

    @Test
    fun encodeHandshakeProtocolDoubleEncodesDeviceInfoAndRedirect() {
        val profile = YnisonDeviceProfile(
            deviceId = "dev1234567890abc",
            title = "YaWave Desktop",
            type = YnisonDeviceType.WEB_DESKTOP,
            appName = "YaWave",
            appVersion = "2.1.0",
        )
        val redirect = YnisonRedirectResponse(
            host = "ynison.music.yandex.ru",
            redirectTicket = "ticket-xyz",
            sessionId = 987654321012345L,
        )

        val header = YnisonV2Codec.encodeHandshakeProtocol(profile, redirect)
        assertTrue(header.startsWith("Bearer, v2, "))
        val encoded = header.removePrefix("Bearer, v2, ")
        assertFalse(encoded.contains("{"), "Outer JSON must be percent-encoded")

        val decodedOuter = percentDecode(encoded)
        val outerObj = json.parseToJsonElement(decodedOuter).jsonObject
        assertEquals("dev1234567890abc", outerObj["Ynison-Device-Id"]?.jsonPrimitive?.content)
        assertEquals("ticket-xyz", outerObj["Ynison-Redirect-Ticket"]?.jsonPrimitive?.content)
        assertEquals("987654321012345", outerObj["Ynison-Session-Id"]?.jsonPrimitive?.content)

        val infoPrim = outerObj["Ynison-Device-Info"]?.jsonPrimitive
        assertNotNull(infoPrim)
        assertTrue(infoPrim.isString, "Ynison-Device-Info must be a JSON string (double-encoded)")
        val innerObj = json.parseToJsonElement(infoPrim.content).jsonObject
        assertEquals("YaWave", innerObj["app_name"]?.jsonPrimitive?.content)
        assertEquals("2.1.0", innerObj["app_version"]?.jsonPrimitive?.content)
        assertEquals("9", innerObj["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun sanitizeSpeedAndLimitStatusClampCorrectly() {
        assertEquals(1.0, YnisonV2Codec.sanitizeSpeed(Double.NaN))
        assertEquals(1.0, YnisonV2Codec.sanitizeSpeed(Double.POSITIVE_INFINITY))
        assertEquals(1.0, YnisonV2Codec.sanitizeSpeed(0.0))
        assertEquals(1.0, YnisonV2Codec.sanitizeSpeed(-1.5))
        assertEquals(0.25, YnisonV2Codec.sanitizeSpeed(0.1))
        assertEquals(4.0, YnisonV2Codec.sanitizeSpeed(10.0))
        assertEquals(1.5, YnisonV2Codec.sanitizeSpeed(1.5))

        val clamped = YnisonV2Codec.limitStatus(
            YnisonPlayingStatus(progressMs = 250_000L, durationMs = 180_000L, paused = false, playbackSpeed = 5.0),
        )
        assertEquals(180_000L, clamped.progressMs)
        assertEquals(180_000L, clamped.durationMs)
        assertEquals(4.0, clamped.playbackSpeed)

        val zeroDur = YnisonV2Codec.limitStatus(
            YnisonPlayingStatus(progressMs = 50_000L, durationMs = 0L, paused = false),
        )
        assertEquals(0L, zeroDur.progressMs)
        assertEquals(0L, zeroDur.durationMs)

        val infinite = YnisonV2Codec.limitStatus(
            YnisonPlayingStatus(progressMs = 50_000L, durationMs = 180_000L, paused = false),
            isInfiniteOrLocal = true,
        )
        assertEquals(0L, infinite.progressMs)
        assertEquals(0L, infinite.durationMs)
    }

    @Test
    fun rewindConnectStatusRewindsOnlyWhenPlaying() {
        val playing = YnisonPlayingStatus(progressMs = 10_000L, durationMs = 200_000L, paused = false, playbackSpeed = 1.5)
        val rewound = YnisonV2Codec.rewindConnectStatus(playing, actionTimestampMs = 1_000L, nowMs = 3_000L)
        assertEquals(7_000L, rewound.progressMs)

        val floored = YnisonV2Codec.rewindConnectStatus(playing, actionTimestampMs = 1_000L, nowMs = 50_000L)
        assertEquals(0L, floored.progressMs)

        val paused = playing.copy(paused = true)
        val unchanged = YnisonV2Codec.rewindConnectStatus(paused, actionTimestampMs = 1_000L, nowMs = 3_000L)
        assertEquals(10_000L, unchanged.progressMs)
    }

    @Test
    fun buildQueueWindowSlices300TrackQueueWithShuffleAndWaveInvariants() {
        val tracks = (0 until 300).map { i ->
            YnisonTrackPlayable(track = YnisonTrackRef(id = "t$i", albumId = "a$i"))
        }
        val shuffle = (0 until 300).reversed().toList()

        val waveWindow = YnisonV2Codec.buildQueueWindow(
            fullPlayableList = tracks,
            currentIndex = 180,
            liveIndex = 190,
            shuffleIndices = shuffle,
            hasWaveEntity = true,
        )
        assertEquals(150, waveWindow.playableList.size)
        assertEquals(150, waveWindow.windowToFullIndices.size)
        assertEquals(180, waveWindow.windowToFullIndices[waveWindow.currentPlayableIndex])
        assertTrue(waveWindow.currentPlayableIndex <= waveWindow.livePlayableIndex)
        assertTrue(waveWindow.livePlayableIndex < waveWindow.playableList.size)
        assertEquals(190, waveWindow.windowToFullIndices[waveWindow.livePlayableIndex])

        val remappedShuffle = assertNotNull(waveWindow.shuffleIndices)
        assertEquals(150, remappedShuffle.size)
        assertEquals((0 until 150).toSet(), remappedShuffle.toSet())
        // Reversed input order preserved within window
        assertEquals((149 downTo 0).toList(), remappedShuffle)

        val nonWaveWindow = YnisonV2Codec.buildQueueWindow(
            fullPlayableList = tracks,
            currentIndex = 180,
            liveIndex = 190,
            shuffleIndices = null,
            hasWaveEntity = false,
        )
        assertEquals(150, nonWaveWindow.livePlayableIndex)
        assertNull(nonWaveWindow.shuffleIndices)
    }

    @Test
    fun encodeActiveDeviceNullOmitsDeviceId() {
        val clearEncoded = YnisonV2Codec.encodeRequest(YnisonV2Request.ActiveDevice(rid = "r1", deviceId = null))
        val clearRoot = json.parseToJsonElement(clearEncoded).jsonObject
        assertEquals("0.0.1", clearRoot["target_api_version"]?.jsonObject?.get("version")?.jsonPrimitive?.content)
        assertEquals("DO_NOT_INTERCEPT_BY_DEFAULT", clearRoot["activity_interception_type"]?.jsonPrimitive?.content)
        val activeObj = clearRoot["active_device_command"]?.jsonObject
        assertNotNull(activeObj)
        assertFalse("device_id" in activeObj, "ActiveDevice(null) must omit device_id")

        val setEncoded = YnisonV2Codec.encodeRequest(YnisonV2Request.ActiveDevice(rid = "r2", deviceId = "dev-9"))
        val setObj = json.parseToJsonElement(setEncoded).jsonObject["active_device_command"]?.jsonObject
        assertEquals("dev-9", setObj?.get("device_id")?.jsonPrimitive?.content)
    }

    @Test
    fun encodeConnectAndVolumeAndSessionParamsMatchMarshalXV2WireSchema() {
        val profile = YnisonDeviceProfile(
            deviceId = "dev-1",
            title = "YaWave (Desktop)",
            type = YnisonDeviceType.WEB_DESKTOP,
            appName = "YaWave",
            appVersion = "1.0.0",
            connectionType = YnisonConnectionType.STANDARD,
        )
        val connectEncoded = YnisonV2Codec.encodeRequest(
            YnisonV2Request.Connect(
                rid = "r-conn",
                playerStateSnapshot = YnisonPlayerStateSnapshot(
                    state = YnisonPlayerState(
                        playingStatus = YnisonPlayingStatus(0L, 0L, paused = true),
                        queue = YnisonQueue.EmptyQueue,
                    ),
                    version = YnisonStateVersion("rev-0", 0L),
                ),
                profile = profile,
                volume = 0.75,
                isCurrentlyActive = false,
            ),
        )
        val connectRoot = json.parseToJsonElement(connectEncoded).jsonObject
        val cc = assertNotNull(connectRoot["connect_command"]?.jsonObject)
        assertNotNull(cc["player_state_snapshot"]?.jsonObject)
        val ds = assertNotNull(cc["device_snapshot"]?.jsonObject)
        assertEquals("STANDARD", ds["connection_type"]?.jsonPrimitive?.content)
        assertEquals("false", ds["is_currently_active"]?.jsonPrimitive?.content)
        assertEquals(0.75, ds["volume_info"]?.jsonObject?.get("volume")?.jsonPrimitive?.content?.toDouble())

        val volEncoded = YnisonV2Codec.encodeRequest(YnisonV2Request.Volume(rid = "r-vol", deviceId = "dev-1", volume = 0.5))
        val vc = assertNotNull(json.parseToJsonElement(volEncoded).jsonObject["volume_command"]?.jsonObject)
        assertEquals("dev-1", vc["device_id"]?.jsonPrimitive?.content)
        assertEquals(0.5, vc["volume_info"]?.jsonObject?.get("volume")?.jsonPrimitive?.content?.toDouble())

        val spEncoded = YnisonV2Codec.encodeRequest(
            YnisonV2Request.SessionParams(rid = "r-sp", muteEventsIfPassive = true, connectionType = YnisonConnectionType.PRIVATE_GROUP),
        )
        val spc = assertNotNull(json.parseToJsonElement(spEncoded).jsonObject["session_params_command"]?.jsonObject)
        assertEquals("true", spc["mute_events_if_passive"]?.jsonPrimitive?.content)
        assertEquals("PRIVATE_GROUP", spc["connection_type"]?.jsonPrimitive?.content)
    }

    @Test
    fun decodeActiveDeviceUpdateAndColonBackoffAndSessionObject() {
        val handoverJson = """
            {
              "rid": "r-ho",
              "active_device_update": {
                "full_state": {
                  "active_device_id": "dev-b",
                  "devices": [
                    {
                      "info": {"device_id": "dev-b", "title": "Phone", "type": "ANDROID", "app_name": "YaMusic", "app_version": "1.0"},
                      "capabilities": {"can_be_player": true, "can_be_remote_controller": true, "can_be_volume_controlled": true},
                      "volume_info": {"volume": 0.42},
                      "session": {"id": "999888"},
                      "is_offline": false
                    }
                  ],
                  "player_state": {
                    "version": {"revision": "rev-ho", "action_timestamp_ms": "1700000005000"},
                    "state": {
                      "playing_status": {"progress_ms": "5000", "duration_ms": "120000", "paused": false, "playback_speed": 1.0},
                      "queue": {"analytics_context": {"from": "wave"}, "empty_queue": {}},
                      "options": {"repeat_mode": "REPEAT_MODE_NONE_BY_DEFAULT"},
                      "fallback_meta": {"title": ""}
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val evt = assertIs<YnisonV2Event.FullState>(YnisonV2Codec.decodeEvent(handoverJson))
        assertTrue(evt.isHandover)
        assertEquals("dev-b", evt.fullState.activeDeviceId)
        assertEquals(999888L, evt.fullState.devices.single().sessionId)
        assertEquals(0.42, evt.fullState.devices.single().volume)

        val colonErr = YnisonV2Codec.decodeEvent(
            """{"rid":"r-b","error":{"message":"rebalance","extra_headers":{"ynison-error-code":"300100001","ynison-backoff-millis":"0:1000:5000:30000"}}}""",
        )
        val errEvt = assertIs<YnisonV2Event.ServerError>(colonErr)
        assertTrue(errEvt.error.isRebalance)
        assertEquals(listOf(0L, 1000L, 5000L, 30000L), errEvt.error.backoffMillis)
    }

    @Test
    fun encodeInt64FieldsAsStrings() {
        val req = YnisonV2Request.PlayerStateUpdate(
            rid = "rid-status",
            version = YnisonStateVersion(revision = "rev-1", actionTimestampMs = 1_700_000_000_123L),
            command = YnisonPlayerStateUpdateKind.UpdatePlayingStatus(
                YnisonPlayingStatus(progressMs = 12_345L, durationMs = 240_000L, paused = false, playbackSpeed = 1.0),
            ),
        )
        val root = json.parseToJsonElement(YnisonV2Codec.encodeRequest(req)).jsonObject
        val update = root["player_state_command"]!!.jsonObject
        val tsPrim = update["version"]!!.jsonObject["action_timestamp_ms"]!!.jsonPrimitive
        assertTrue(tsPrim.isString, "action_timestamp_ms must be encoded as JSON string")
        assertEquals("1700000000123", tsPrim.content)

        val status = update["update_playing_status"]!!.jsonObject
        assertTrue(status["progress_ms"]!!.jsonPrimitive.isString)
        assertTrue(status["duration_ms"]!!.jsonPrimitive.isString)
        assertEquals("12345", status["progress_ms"]!!.jsonPrimitive.content)
        assertEquals("240000", status["duration_ms"]!!.jsonPrimitive.content)
    }

    @Test
    fun encodeAndDecodeAll13PlayerCommandsRoundTrip() {
        val commands: List<YnisonPlayerCommand> = listOf(
            YnisonPlayerCommand.Play,
            YnisonPlayerCommand.Pause,
            YnisonPlayerCommand.Next,
            YnisonPlayerCommand.Prev(force = true),
            YnisonPlayerCommand.Seek(positionMs = 45_678L),
            YnisonPlayerCommand.PlayItem(index = 7),
            YnisonPlayerCommand.SetRepeatMode(YnisonRepeatMode.REPEAT_MODE_ALL),
            YnisonPlayerCommand.SetShuffleMode(YnisonShuffleMode.SHUFFLE_MODE_ON),
            YnisonPlayerCommand.SetPlaybackSpeed(speed = 1.25),
            YnisonPlayerCommand.AddTracksToQueue(
                tracks = listOf(YnisonTrackRef("101", "202"), YnisonTrackRef("103")),
                insertIndex = 2,
                trackSource = YnisonTrackSource.PhonotekaSource(
                    entity = YnisonPhonotekaEntity.Album("202", YnisonAlbumType.ALBUM_TYPE_SINGLE),
                    entityContext = YnisonEntityContext.USER_TRACKS,
                    analyticsContext = YnisonAnalyticsContext(from = "album", navigationId = "nav-1"),
                ),
            ),
            YnisonPlayerCommand.MoveInQueue(sourceIndex = 3, destinationIndex = 1),
            YnisonPlayerCommand.RemoveFromQueue(indices = listOf(0, 4, 9)),
            YnisonPlayerCommand.PerformPlaybackRequest(
                analyticsContext = YnisonAnalyticsContext(from = "wave", playbackActionId = "act-1"),
                request = YnisonPlaybackStartRequest.PlayWave(
                    seeds = listOf("user:onyourwave"),
                    startTrackId = "tr-99",
                    startType = WaveStartType.START_FROM_RECOMMENDED_TRACK,
                ),
            ),
        )

        for ((idx, cmd) in commands.withIndex()) {
            val encoded = YnisonV2Codec.encodeRequest(
                YnisonV2Request.PlayerCommandRequest(
                    rid = "cmd-$idx",
                    expectedRevision = "rev-$idx",
                    command = cmd,
                ),
            )
            // Verify Seek position_ms is string
            if (cmd is YnisonPlayerCommand.Seek) {
                val posPrim = json.parseToJsonElement(encoded).jsonObject["player_command"]!!
                    .jsonObject["seek"]!!.jsonObject["position_ms"]!!.jsonPrimitive
                assertTrue(posPrim.isString)
            }
            val decoded = YnisonV2Codec.decodeEvent(encoded)
            val fwd = assertIs<YnisonV2Event.ForwardedPlayerCommand>(decoded)
            assertEquals("cmd-$idx", fwd.rid)
            assertEquals("rev-$idx", fwd.expectedRevision)
            assertEquals(cmd, fwd.command)
        }
    }

    @Test
    fun decodeRedirectSupportsSnakeAndCamelCaseAndValidates() {
        val camel = YnisonV2Codec.decodeRedirect(
            """{"host":"ynison.music.yandex.ru","redirectTicket":"tk1","sessionId":"123456","keepAliveParams":{"keepAliveTimeSeconds":15,"keepAliveTimeoutSeconds":10}}""",
        )
        assertEquals("ynison.music.yandex.ru", camel.host)
        assertEquals("tk1", camel.redirectTicket)
        assertEquals(123456L, camel.sessionId)
        assertEquals(YnisonKeepAliveParams(15, 10), camel.keepAliveParams)

        val fallback = YnisonV2Codec.decodeRedirect(
            """{"host":"ynison.music.yandex.ru","redirect_ticket":"tk2","session_id":777}""",
        )
        assertEquals(YnisonKeepAliveParams(20, 20), fallback.keepAliveParams)

        assertFailsWith<IllegalArgumentException> {
            YnisonV2Codec.decodeRedirect("""{"host":"","redirect_ticket":"tk","session_id":"1"}""")
        }
        assertFailsWith<IllegalArgumentException> {
            YnisonV2Codec.decodeRedirect("""{"host":"ynison.music.yandex.ru","redirect_ticket":"tk","session_id":"0"}""")
        }
    }

    @Test
    fun decodeEventHandlesCamelCaseFullStateAndErrorCodes() {
        val camelFullState = """
            {
              "rid": "r-full",
              "event": {
                "isHandover": true,
                "fullState": {
                  "activeDeviceId": "dev-a",
                  "devices": [
                    {
                      "info": {"deviceId": "dev-a", "title": "Phone", "type": "ANDROID", "appName": "YaWave", "appVersion": "1.0"},
                      "capabilities": {"canBePlayer": true, "canBeRemoteController": true, "canBeVolumeControlled": true},
                      "volume": 0.65,
                      "sessionId": "555"
                    }
                  ],
                  "playerState": {
                    "version": {"revision": "rev-42", "actionTimestampMs": 1700000000000},
                    "state": {
                      "playingStatus": {"progressMs": "12000", "durationMs": 180000, "paused": false, "playbackSpeed": 1.0},
                      "options": {"repeatMode": "REPEAT_MODE_ONE", "shuffleIndices": [1, 0]},
                      "fallbackMeta": {"title": "Song", "coverUrl": "https://example.com/c.jpg"},
                      "queue": {
                        "analyticsContext": {"from": "playlist"},
                        "waveQueue": {
                          "currentPlayableIndex": 0,
                          "livePlayableIndex": 1,
                          "playableList": [
                            {"track": {"id": "10", "albumId": "20"}, "trackSourceKey": 0}
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val fullEvt = assertIs<YnisonV2Event.FullState>(YnisonV2Codec.decodeEvent(camelFullState))
        assertEquals("r-full", fullEvt.rid)
        assertTrue(fullEvt.isHandover)
        assertEquals("dev-a", fullEvt.fullState.activeDeviceId)
        assertEquals("rev-42", fullEvt.fullState.playerState.version.revision)
        assertEquals(12_000L, fullEvt.fullState.playerState.state.playingStatus.progressMs)
        assertEquals(180_000L, fullEvt.fullState.playerState.state.playingStatus.durationMs)
        assertEquals(YnisonRepeatMode.REPEAT_MODE_ONE, fullEvt.fullState.playerState.state.options.repeatMode)
        assertEquals(listOf(1, 0), fullEvt.fullState.playerState.state.options.shuffleIndices)
        val q = assertIs<YnisonQueue.WaveQueue>(fullEvt.fullState.playerState.state.queue)
        assertEquals("10", q.playableList.single().track.id)

        // V1 fallback error merging extra_headers + details case-insensitively
        val v1FallbackRaw = """
            {
              "rid": "r-err",
              "error": {
                "message": "active device uses v1",
                "grpc_code": 9,
                "extra_headers": {
                  "Ynison-Error-Code": "400090004",
                  "YNISON-BACKOFF-MILLIS": "500, 1500, 5000",
                  "Ynison-Go-Away-For-Seconds": "12"
                },
                "details": [
                  {
                    "contract_code": "CONTRACT_V1_FALLBACK_REQUIRED",
                    "reason": "ACTIVE_DEVICE_USES_V1",
                    "command_applied": false
                  }
                ]
              }
            }
        """.trimIndent()
        val errEvt = assertIs<YnisonV2Event.ServerError>(YnisonV2Codec.decodeEvent(v1FallbackRaw))
        val err = errEvt.error
        assertTrue(err.isActiveDeviceV1FallbackRequired)
        assertFalse(err.isDeviceDisplaced)
        assertFalse(err.isRebalance)
        assertFalse(err.isProtocolUnsupported)
        assertFalse(err.isUnauthorized)
        assertEquals(listOf(500L, 1500L, 5000L), err.backoffMillis)
        assertEquals(12L, err.goAwaySeconds)
        assertEquals("r-err", err.rid)
    }

    @Test
    fun playerOptionsEncodesAndDecodesNestedShufflePlayableIndices() {
        val req = YnisonV2Request.PlayerStateUpdate(
            rid = "r-opt",
            version = YnisonStateVersion("rev-opt", 1700000000000L),
            command = YnisonPlayerStateUpdateKind.UpdateOptions(
                YnisonPlayerOptions(
                    repeatMode = YnisonRepeatMode.REPEAT_MODE_ALL,
                    shuffleIndices = listOf(2, 0, 1),
                ),
            ),
        )
        val encoded = YnisonV2Codec.encodeRequest(req)
        assertTrue(encoded.contains("\"shuffle\":{\"playable_indices\":[2,0,1]}"), "Encoded options JSON: $encoded")
        assertFalse(encoded.contains("\"shuffle_indices\""), "Must not emit flat shuffle_indices: $encoded")

        // Round-trip decode via ForwardedPlayerStateCommand with nested shuffle.playable_indices
        val nestedEventJson = """
            {
              "rid": "r-opt-in",
              "event": {
                "forwarded_player_state_command": {
                  "version": {"revision": "rev-in", "action_timestamp_ms": 1700000001000},
                  "update_options": {
                    "repeat_mode": "REPEAT_MODE_ALL",
                    "shuffle": {"playable_indices": [2, 0, 1]}
                  }
                }
              }
            }
        """.trimIndent()
        val decoded = assertIs<YnisonV2Event.ForwardedPlayerStateCommand>(YnisonV2Codec.decodeEvent(nestedEventJson))
        val cmd = assertIs<YnisonPlayerStateUpdateKind.UpdateOptions>(decoded.command)
        assertEquals(YnisonRepeatMode.REPEAT_MODE_ALL, cmd.options.repeatMode)
        assertEquals(listOf(2, 0, 1), cmd.options.shuffleIndices)
    }

    @Test
    fun scrubSensitiveTextRedactsTokensTicketsAndProtocol() {
        val raw = """Authorization: OAuth y0_AgAAAA_secret_token Sec-WebSocket-Protocol: Bearer, v2, %7B%22ticket%22%7D {"redirect_ticket":"tk-999"}"""
        val scrubbed = YnisonV2Codec.scrubSensitiveText(raw)
        assertFalse(scrubbed.contains("y0_AgAAAA_secret_token"))
        assertFalse(scrubbed.contains("%7B%22ticket%22%7D"))
        assertFalse(scrubbed.contains("tk-999"))
        assertTrue(scrubbed.contains("<redacted>"))
    }

    private fun percentDecode(input: String): String {
        val out = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '%' && i + 2 < input.length) {
                out.add(input.substring(i + 1, i + 3).toInt(16).toByte())
                i += 3
            } else {
                out.add(input[i].code.toByte())
                i += 1
            }
        }
        return out.toByteArray().decodeToString()
    }
}
