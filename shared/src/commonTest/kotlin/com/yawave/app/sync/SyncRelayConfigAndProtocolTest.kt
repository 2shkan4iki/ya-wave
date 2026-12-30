package com.yawave.app.sync

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.sync.clock.ClockSynchronizer
import com.yawave.app.sync.clock.NtpClockSynchronizer
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.relay.DEFAULT_SYNC_RELAY_API_KEY
import com.yawave.app.sync.relay.DEFAULT_SYNC_RELAY_URL
import com.yawave.app.sync.relay.KtorSyncRelayClient
import com.yawave.app.sync.relay.RelayHostInbound
import com.yawave.app.sync.relay.RelayWireCodec
import com.yawave.app.sync.relay.buildRelayHttpUrl
import com.yawave.app.sync.relay.buildRelayWsUrl
import com.yawave.app.sync.relay.classifyGuestRelayCloseReason
import com.yawave.app.sync.relay.classifyHostRelayCloseReason
import com.yawave.app.sync.relay.extractRelayHostLabel
import com.yawave.app.sync.relay.formatJoinCode
import com.yawave.app.sync.relay.normalizeJoinCode
import com.yawave.app.sync.relay.normalizeRelayBaseUrl
import com.yawave.app.sync.relay.resolveEffectiveRelayApiKey
import com.yawave.app.sync.relay.resolveEffectiveRelayBaseUrl
import com.yawave.app.sync.relay.validateRelayWsPath
import com.yawave.app.sync.transport.TransportKind
import io.ktor.websocket.CloseReason
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SyncRelayConfigAndProtocolTest {

    @Test
    fun urlNormalizationAndPathPrefixPreservation() {
        assertEquals(DEFAULT_SYNC_RELAY_URL, normalizeRelayBaseUrl(""))
        assertEquals(DEFAULT_SYNC_RELAY_URL, normalizeRelayBaseUrl("   "))
        assertEquals("https://censor.kajitsy.xyz/sync", normalizeRelayBaseUrl("https://censor.kajitsy.xyz/sync/"))
        assertEquals("https://censor.kajitsy.xyz/sync", normalizeRelayBaseUrl("censor.kajitsy.xyz/sync///"))
        assertEquals("http://127.0.0.1:8080", normalizeRelayBaseUrl("http://127.0.0.1:8080/"))

        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("ftp://example.com/sync") }
        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("https://example.com/sync?a=1") }
        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("https://example.com/sync bad") }
        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("https://:8080") }
        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("https://example.com\\sync") }
        assertFailsWith<IllegalArgumentException> { normalizeRelayBaseUrl("https://a:b:8080/sync") }

        assertEquals(DEFAULT_SYNC_RELAY_URL, resolveEffectiveRelayBaseUrl(null))
        assertEquals(DEFAULT_SYNC_RELAY_URL, resolveEffectiveRelayBaseUrl(""))
        assertEquals(DEFAULT_SYNC_RELAY_URL, resolveEffectiveRelayBaseUrl("ftp://invalid"))
        assertEquals("http://127.0.0.1:8080/sync", resolveEffectiveRelayBaseUrl("http://127.0.0.1:8080/sync/"))

        assertEquals(
            "https://censor.kajitsy.xyz/sync/v1/rooms",
            buildRelayHttpUrl("https://censor.kajitsy.xyz/sync", "/v1/rooms"),
        )
        assertEquals(
            "https://censor.kajitsy.xyz/sync/v1/rooms/resolve",
            buildRelayHttpUrl("https://censor.kajitsy.xyz/sync/", "v1/rooms/resolve"),
        )
        assertEquals(
            "wss://censor.kajitsy.xyz/sync/v1/rooms/r1/ws",
            buildRelayWsUrl("https://censor.kajitsy.xyz/sync", "/v1/rooms/r1/ws"),
        )
        assertEquals(
            "ws://127.0.0.1:8080/v1/rooms/r1/ws",
            buildRelayWsUrl("http://127.0.0.1:8080", "/v1/rooms/r1/ws"),
        )
        assertEquals("censor.kajitsy.xyz", extractRelayHostLabel("https://censor.kajitsy.xyz/sync"))
        assertEquals("127.0.0.1:8080", extractRelayHostLabel("http://127.0.0.1:8080/sync"))

        assertTrue(DEFAULT_SYNC_RELAY_API_KEY.isNotBlank())
        assertEquals(DEFAULT_SYNC_RELAY_API_KEY, resolveEffectiveRelayApiKey(null, null))
        assertEquals(DEFAULT_SYNC_RELAY_API_KEY, resolveEffectiveRelayApiKey("  ", ""))
        assertEquals(DEFAULT_SYNC_RELAY_API_KEY, resolveEffectiveRelayApiKey("", "https://censor.kajitsy.xyz/sync/"))
        assertEquals("", resolveEffectiveRelayApiKey("", "http://127.0.0.1:8080"))
        assertEquals("custom-key", resolveEffectiveRelayApiKey("  custom-key  ", "http://127.0.0.1:8080"))
        assertEquals("custom-key", resolveEffectiveRelayApiKey("custom-key", null))
    }

    @Test
    fun joinCodeNormalizationAndFormatting() {
        assertEquals("ABCDEFGH", normalizeJoinCode("abcd-efgh"))
        assertEquals("ABCD1234", normalizeJoinCode("  ab cd - 12 34 99 "))
        assertEquals("ABCD-EFGH", formatJoinCode("abcdefgh"))
        assertEquals("ABCD-EF", formatJoinCode("abcd-ef"))
        assertEquals("ABC", formatJoinCode("abc"))
    }

    @Test
    fun invitePayloadRemoteRelayUriRoundTrip() {
        val original = SyncInvitePayload(
            roomId = "room-remote-42",
            hostPlatform = "desktop",
            transportMode = InviteTransportMode.REMOTE_RELAY,
            sessionToken = "guest-tok-999",
            relayUrl = "https://censor.kajitsy.xyz/sync",
            joinCode = "ABCD-EFGH",
            wsPath = "/v1/rooms/room-remote-42/ws",
        )
        val uri = original.toUri()
        assertTrue(uri.contains("mode=REMOTE_RELAY"))
        assertTrue(uri.contains("relay="))
        assertTrue(uri.contains("code=ABCD-EFGH"))
        assertTrue(uri.contains("wsPath="))

        val decoded = SyncInvitePayload.fromUri(uri)
        assertEquals(InviteTransportMode.REMOTE_RELAY, decoded.transportMode)
        assertEquals("room-remote-42", decoded.roomId)
        assertEquals("guest-tok-999", decoded.sessionToken)
        assertEquals("https://censor.kajitsy.xyz/sync", decoded.relayUrl)
        assertEquals("ABCD-EFGH", decoded.joinCode)
        assertEquals("/v1/rooms/room-remote-42/ws", decoded.wsPath)

        // Legacy LAN invite without remote params remains backward compatible
        val lan = SyncInvitePayload(
            roomId = "room-lan-1",
            hostPlatform = "android",
            transportMode = InviteTransportMode.LAN_BONJOUR,
            hostIp = "192.168.1.5",
            port = 8765,
            sessionToken = "lan-tok",
        )
        val decodedLan = SyncInvitePayload.fromUri(lan.toUri())
        assertNull(decodedLan.relayUrl)
        assertNull(decodedLan.joinCode)
        assertNull(decodedLan.wsPath)
    }

    @Test
    fun relayWireCodecEncodesAndDecodesHostEnvelopes() {
        val welcome = RelayWireCodec.decodeHostInbound("""{"op":"welcome","room_id":"r1","peers":["p1","p2"]}""")
        val w = assertIs<RelayHostInbound.Welcome>(welcome)
        assertEquals("r1", w.roomId)
        assertEquals(listOf("p1", "p2"), w.peers)

        val joined = RelayWireCodec.decodeHostInbound("""{"op":"peer_joined","peer_id":"p3","peers":["p1","p2","p3"]}""")
        val j = assertIs<RelayHostInbound.PeerJoined>(joined)
        assertEquals("p3", j.peerId)
        assertEquals(3, j.peers.size)

        val left = RelayWireCodec.decodeHostInbound("""{"op":"peer_left","peer_id":"p2","peers":["p1","p3"]}""")
        val l = assertIs<RelayHostInbound.PeerLeft>(left)
        assertEquals("p2", l.peerId)
        assertEquals(listOf("p1", "p3"), l.peers)

        val ping = SyncMessage.Ping(seq = 7L, clientSendMonoMs = 1234L)
        val broadcastJson = RelayWireCodec.encodeHostSend(targetPeerId = null, message = ping)
        val parsedBroadcast = Json.parseToJsonElement(broadcastJson).jsonObject
        assertEquals("send", parsedBroadcast["op"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, parsedBroadcast["to"])
        val payloadObj = parsedBroadcast["payload"]!!.jsonObject
        assertEquals("PING", payloadObj["type"]?.jsonPrimitive?.content)

        val unicastJson = RelayWireCodec.encodeHostSend(targetPeerId = "peer-1", message = ping)
        val parsedUnicast = Json.parseToJsonElement(unicastJson).jsonObject
        assertEquals("peer-1", parsedUnicast["to"]?.jsonPrimitive?.content)

        val inboundMsgRaw = """{"op":"message","from":"peer-1","payload":${parsedBroadcast["payload"]}}"""
        val decodedMsg = assertIs<RelayHostInbound.Message>(RelayWireCodec.decodeHostInbound(inboundMsgRaw))
        assertEquals("peer-1", decodedMsg.from)
        val decodedPing = assertIs<SyncMessage.Ping>(decodedMsg.payload)
        assertEquals(7L, decodedPing.seq)
        assertEquals(1234L, decodedPing.clientSendMonoMs)

        val kickJson = Json.parseToJsonElement(RelayWireCodec.encodeHostKick("peer-1", "incompatible")).jsonObject
        assertEquals("kick", kickJson["op"]?.jsonPrimitive?.content)
        assertEquals("peer-1", kickJson["peer_id"]?.jsonPrimitive?.content)
        assertEquals("incompatible", kickJson["reason"]?.jsonPrimitive?.content)

        val closeJson = Json.parseToJsonElement(RelayWireCodec.encodeHostClose()).jsonObject
        assertEquals("close", closeJson["op"]?.jsonPrimitive?.content)
    }

    @Test
    fun ntpRecommendedBurstCountForRemoteRelayIsSeven() {
        assertEquals(
            ClockSynchronizer.DEFAULT_REMOTE_BURST_COUNT,
            NtpClockSynchronizer.recommendedBurstCount(TransportKind.REMOTE_RELAY_WEBSOCKET),
        )
        assertEquals(7, NtpClockSynchronizer.recommendedBurstCount(TransportKind.REMOTE_RELAY_WEBSOCKET))
    }

    @Test
    fun wsPathValidationRejectsTraversalAndInjection() {
        assertEquals("/v1/rooms/room_1-abc/ws", validateRelayWsPath("/v1/rooms/room_1-abc/ws"))
        assertEquals("/v1/rooms/r1/ws", validateRelayWsPath("  /v1/rooms/r1/ws  "))

        assertNull(validateRelayWsPath("/v1/rooms/../admin/ws"))
        assertNull(validateRelayWsPath("/v1/rooms/r1/ws?token=leak"))
        assertNull(validateRelayWsPath("/v1/rooms/r1/ws#frag"))
        assertNull(validateRelayWsPath("/v1/rooms/r1\\ws"))
        assertNull(validateRelayWsPath("/v2/rooms/r1/ws"))
        assertNull(validateRelayWsPath("/v1/rooms//ws"))
        assertNull(validateRelayWsPath("/v1/rooms/${"a".repeat(65)}/ws"))

        assertFailsWith<IllegalArgumentException> {
            buildRelayWsUrl(DEFAULT_SYNC_RELAY_URL, "/v1/rooms/../other/ws")
        }
    }

    @Test
    fun webSocketCloseCodeClassificationHandlesPingTimeoutShutdownAndHostDisplacement() {
        // Guest 1001 Ping timeout -> recoverable (null)
        assertNull(classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "Ping timeout")))
        assertNull(classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "ping timeout")))

        // Guest 1001 Host closed room -> non-recoverable, hostClosedRoom = true
        val hostClosed = classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "Host closed room"))
        assertEquals(false, hostClosed?.recoverable)
        assertEquals(true, hostClosed?.hostClosedRoom)

        // Guest 1001 Server shutting down -> non-recoverable, hostClosedRoom = false
        val serverShutdown = classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "Server shutting down"))
        assertEquals(false, serverShutdown?.recoverable)
        assertEquals(false, serverShutdown?.hostClosedRoom)
        assertTrue(serverShutdown?.message?.contains("перезапускается", ignoreCase = true) == true)

        // Guest 1008 / 1013 -> non-recoverable
        val kicked = classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Kicked"))
        assertEquals(false, kicked?.recoverable)
        assertEquals("Kicked", kicked?.message)
        val full = classifyGuestRelayCloseReason(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Room full"))
        assertEquals(false, full?.recoverable)

        // Host 1001 Ping timeout -> recoverable
        val hostPingTimeout = classifyHostRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "Ping timeout"))
        assertEquals(false, hostPingTimeout.nonRecoverable)

        // Host 1001 other -> non-recoverable
        val hostGoingAway = classifyHostRelayCloseReason(CloseReason(CloseReason.Codes.GOING_AWAY, "Server shutting down"))
        assertEquals(true, hostGoingAway.nonRecoverable)

        // Host 1000 Host reconnected / Room closed -> non-recoverable
        assertEquals(true, classifyHostRelayCloseReason(CloseReason(CloseReason.Codes.NORMAL, "Host reconnected")).nonRecoverable)
        assertEquals(true, classifyHostRelayCloseReason(CloseReason(CloseReason.Codes.NORMAL, "room closed")).nonRecoverable)
        assertEquals(false, classifyHostRelayCloseReason(CloseReason(CloseReason.Codes.NORMAL, "Idle")).nonRecoverable)
    }

    @Test
    fun ktorSyncRelayClientHandlesCreateResolveCloseAndErrors() = runTest {
        val requests = mutableListOf<Triple<HttpMethod, String, String?>>()
        val engine = MockEngine { request ->
            val url = request.url.toString()
            requests += Triple(request.method, url, request.headers["X-Relay-Api-Key"] ?: request.headers["X-Sync-Token"])
            when {
                request.method == HttpMethod.Post && url.endsWith("/sync/v1/rooms") -> respond(
                    content = """{"room_id":"r-99","join_code":"ABCD-EFGH","host_token":"ht-1","guest_token":"gt-1","ws_path":"/v1/rooms/r-99/ws","expires_in_sec":120}""",
                    status = HttpStatusCode.Created,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                request.method == HttpMethod.Post && url.endsWith("/sync/v1/rooms/resolve") -> {
                    val bodyText = (request.body as? TextContent)?.text.orEmpty()
                    when {
                        bodyText.contains("ABCD-EFGH") -> respond(
                            content = """{"room_id":"r-99","guest_token":"gt-1","ws_path":"/v1/rooms/r-99/ws"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                        bodyText.contains("RATE-LIMI") -> respond(
                            content = "rate limited",
                            status = HttpStatusCode.TooManyRequests,
                            headers = headersOf(HttpHeaders.RetryAfter, "15"),
                        )
                        else -> respond(
                            content = "not found",
                            status = HttpStatusCode.NotFound,
                        )
                    }
                }
                request.method == HttpMethod.Delete && url.endsWith("/sync/v1/rooms/r-99") -> respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
                else -> respond(content = "unexpected", status = HttpStatusCode.InternalServerError)
            }
        }
        val httpClient = HttpClientFactory.create(engine)
        val client = KtorSyncRelayClient(httpClient = httpClient)

        val created = client.createRoom(DEFAULT_SYNC_RELAY_URL, maxPeers = 16, apiKey = "secret-key").getOrThrow()
        assertEquals("r-99", created.roomId)
        assertEquals("ABCD-EFGH", created.joinCode)
        assertEquals("ht-1", created.hostToken)
        assertEquals("gt-1", created.guestToken)
        assertEquals("/v1/rooms/r-99/ws", created.wsPath)
        assertEquals("secret-key", requests.last().third)

        val resolved = client.resolveJoinCode(DEFAULT_SYNC_RELAY_URL, "abcdefgh").getOrThrow()
        assertEquals("r-99", resolved.roomId)
        assertEquals("gt-1", resolved.guestToken)

        val notFound = client.resolveJoinCode(DEFAULT_SYNC_RELAY_URL, "ZZZZ-ZZZZ")
        assertTrue(notFound.isFailure)
        assertTrue(notFound.exceptionOrNull()?.message?.contains("не найдена", ignoreCase = true) == true)

        val rateLimited = client.resolveJoinCode(DEFAULT_SYNC_RELAY_URL, "RATELIMI")
        assertTrue(rateLimited.isFailure)
        assertTrue(rateLimited.exceptionOrNull()?.message?.contains("15") == true)

        val closed = client.closeRoom(DEFAULT_SYNC_RELAY_URL, "r-99", "ht-1")
        assertTrue(closed.isSuccess)
        assertEquals("ht-1", requests.last().third)

        httpClient.close()
    }
}
